/*
 * See the NOTICE file distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as
 * published by the Free Software Foundation; either version 2.1 of
 * the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this software; if not, write to the Free
 * Software Foundation, Inc., 51 Franklin St, Fifth Floor, Boston, MA
 * 02110-1301 USA, or see the FSF site: http://www.fsf.org.
 */
package org.xwiki.contrib.pageapproval.internal.listener;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalActions;
import org.xwiki.contrib.pageapproval.internal.ApprovalConfiguration;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRangeExtension;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.ReadRestriction;
import org.xwiki.contrib.pageapproval.internal.RecordsMapper;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.contrib.pageapproval.internal.VersionHistory;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.contrib.pageapproval.internal.WhitelistComparator;
import org.xwiki.contrib.pageapproval.internal.WriteMode;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.observation.EventListener;
import org.xwiki.observation.ObservationManager;
import org.xwiki.observation.event.Event;
import org.xwiki.security.authorization.ContextualAuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.user.CurrentUserReference;
import org.xwiki.user.UserReferenceResolver;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.DocumentRevisionProvider;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.internal.store.StoreConfiguration;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.when;

/**
 * Archiving and restoring an approved page keep it covered: the service's hidden-flag save
 * reaches the real coverage listener, which extends the approval over it, and is made outside the records lock, so
 * the listener's write is not overwritten by the archive's own.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
@ComponentList({ApprovalRecords.class, RecordsMapper.class, ApprovalWriteMarker.class, ApprovalActions.class,
    ApprovalRangeExtension.class, CoverageListener.class})
class ArchiveCoverageTest
{
    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final DocumentReference CHILD =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "Approvals");

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @MockComponent
    private ContextualAuthorizationManager authorization;

    @MockComponent
    private VersionHistory versionHistory;

    @MockComponent
    private WhitelistComparator comparator;

    @MockComponent
    private ApprovalConfiguration configuration;

    @MockComponent
    private ReadRestriction readRestriction;

    @MockComponent
    private DocumentRevisionProvider revisionProvider;

    @MockComponent
    private UserReferenceResolver<CurrentUserReference> currentUserResolver;

    @MockComponent
    private ObservationManager observationManager;

    @MockComponent
    private StoreConfiguration storeConfiguration;

    private final List<VersionInfo> history = new ArrayList<>();


    @BeforeEach
    void setUp() throws Exception
    {
        TestClasses.declare(this.oldcore);
        // The history grows with every version of the page the mocked store saves.
        when(this.versionHistory.get(any())).thenAnswer(invocation -> {
            XWikiDocument document = invocation.getArgument(0);
            if (this.history.stream().noneMatch(v -> v.getNumber().equals(document.getVersion()))) {
                this.history.add(new VersionInfo(document.getVersion(), new Date()));
            }
            return new ArrayList<>(this.history);
        });
        when(this.configuration.getWhitelistedClasses()).thenReturn(Set.of());
        when(this.comparator.isWhitelisted(any(), any(), any())).thenReturn(true);
        when(this.authorization.hasAccess(Right.EDIT, CHILD)).thenReturn(true);
        // XWiki's own saveDocument runs over the mocked store, so the updated event fires as in a wiki, with the
        // previous version as the saved document's original; it reaches the real coverage listener. From 17.10.13 the
        // four-argument save delegates to the one taking modifiedByContextUser, which MockitoOldcore stubs too.
        doCallRealMethod().when(this.oldcore.getSpyXWiki()).saveDocument(any(XWikiDocument.class), any(String.class),
            anyBoolean(), any(XWikiContext.class));
        doCallRealMethod().when(this.oldcore.getSpyXWiki()).saveDocument(any(XWikiDocument.class), any(String.class),
            anyBoolean(), anyBoolean(), any(XWikiContext.class));
        EventListener coverage = this.oldcore.getMocker().getInstance(EventListener.class, CoverageListener.NAME);
        doAnswer(invocation -> {
            Event event = invocation.getArgument(0);
            // Delivered as the observation manager would: only events the listener registered.
            if (coverage.getEvents().stream().anyMatch(registered -> registered.matches(event))) {
                coverage.onEvent(event, invocation.getArgument(1), invocation.getArgument(2));
            }
            return null;
        }).when(this.observationManager).notify(any(Event.class), any(), any());
    }

    @Test
    void archivingAndRestoringKeepTheApprovedPageCovered() throws Exception
    {
        this.oldcore.getSpyXWiki().saveDocument(new XWikiDocument(PAGE), this.oldcore.getXWikiContext());
        String approved = page().getVersion();
        this.history.add(new VersionInfo(approved, page().getDate()));
        ApprovalRecords records = this.oldcore.getMocker().getInstance(ApprovalRecords.class);
        Date date = this.history.get(0).getDate();
        records.update(PAGE, current -> current
            .withEvent(ApprovalEvent.builder(ApprovalAction.ENTER).version(approved, date).build())
            .withEvent(ApprovalEvent.builder(ApprovalAction.APPROVE).version(approved, date).toVersion(approved)
                .build()), WriteMode.REPORT, "seed");
        ApprovalActions actions = this.oldcore.getMocker().getInstance(ApprovalActions.class);

        actions.archive(PAGE, null);

        assertTrue(page().isHidden());
        String archived = page().getVersion();
        assertNotEquals(approved, archived, "archiving saves a version");
        assertEquals(archived, approval(records).getToVersion(), "the archived version is covered");

        // Restored by the user who archived: no author changes, and the restore still saves a version.
        actions.restore(PAGE, null);

        assertFalse(page().isHidden());
        assertNotEquals(archived, page().getVersion(), "restoring saves a version");
        assertEquals(page().getVersion(), approval(records).getToVersion(), "the restored version is covered");
    }

    private ApprovalEvent approval(ApprovalRecords records) throws Exception
    {
        return records.load(PAGE).getEvents().stream().filter(e -> e.getAction() == ApprovalAction.APPROVE)
            .findFirst().orElseThrow();
    }

    private XWikiDocument page() throws Exception
    {
        return this.oldcore.getSpyXWiki().getDocument(PAGE, this.oldcore.getXWikiContext());
    }
}
