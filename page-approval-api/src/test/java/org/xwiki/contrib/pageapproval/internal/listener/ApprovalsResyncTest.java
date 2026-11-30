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

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.ReadRestriction;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.RecordsMapper;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.contrib.pageapproval.internal.VersionHistory;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.xwiki.contrib.pageapproval.internal.TestClasses.restriction;

/**
 * Unit tests for {@link ApprovalsResync}: what follows an accepted hand edit of an {@code Approvals} child.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
@ComponentList({ApprovalRecords.class, RecordsMapper.class, ApprovalWriteMarker.class})
class ApprovalsResyncTest
{
    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final DocumentReference CHILD =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "Approvals");

    private static final DocumentReference CREATOR = new DocumentReference(TestClasses.WIKI, "XWiki", "Alice");

    private static final Date D11 = new Date(1_790_000_000_000L);

    private static final List<VersionInfo> HISTORY = List.of(new VersionInfo("1.1", D11));

    private static final Records.Rule APPROVERS =
        new Records.Rule(List.of("edit"), List.of("XWiki.Approvers"), List.of(), true);

    private static final int STORED = 5;

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private ApprovalsResync resync;

    @MockComponent
    private PageStates pageStates;

    @MockComponent
    private VersionHistory versionHistory;

    @MockComponent
    private ReadRestriction readRestriction;

    private RecordsMapper mapper;

    private Records unapproved;

    @BeforeEach
    void setUp() throws Exception
    {
        TestClasses.declare(this.oldcore);
        this.mapper = this.oldcore.getMocker().getInstance(RecordsMapper.class);
        XWikiDocument page = new XWikiDocument(PAGE);
        page.setCreatorReference(CREATOR);
        this.oldcore.getSpyXWiki().saveDocument(page, this.oldcore.getXWikiContext());
        when(this.pageStates.page(PAGE)).thenReturn(page);
        when(this.pageStates.history(any())).thenReturn(HISTORY);
        when(this.versionHistory.get(any())).thenReturn(HISTORY);
        this.unapproved = Records.none().withEvents(List.of(event(ApprovalAction.ENTER, 0)))
            .withRules(List.of(APPROVERS)).withSummary(Records.Summary.EMPTY.withRestriction(restriction(STORED)));
    }

    @Test
    void anAdminsChangeOfTheApproversRewritesTheRestriction() throws Exception
    {
        savedBySpaceAdmin(true);
        Records.Rule others = new Records.Rule(List.of("edit"), List.of("XWiki.Others"), List.of(), true);
        // ReadRestriction.write lifts the stored restriction and writes a new rule, under a new number.
        when(this.readRestriction.write(PAGE, CREATOR, List.of(others), restriction(STORED)))
            .thenReturn(restriction(STORED + 1));

        this.resync.afterHandSave(handSave(this.unapproved, this.unapproved.withRules(List.of(others))));

        verify(this.readRestriction).write(PAGE, CREATOR, List.of(others), restriction(STORED));
        assertEquals(restriction(STORED + 1), stored().getSummary().getRestriction());
    }

    @Test
    void anApprovalAddedByHandLiftsTheRestriction() throws Exception
    {
        Records approved = this.unapproved.withEvents(List.of(event(ApprovalAction.ENTER, 0),
            event(ApprovalAction.APPROVE, 1).toBuilder().toVersion("1.1").build()));
        // ReadRestriction.remove returns the number the summary carries afterwards: none.
        when(this.readRestriction.remove(PAGE, restriction(STORED))).thenReturn(null);

        this.resync.afterHandSave(handSave(this.unapproved, approved));

        verify(this.readRestriction).remove(PAGE, restriction(STORED));
        Records.Summary summary = stored().getSummary();
        assertTrue(summary.isApproved(), "the summary is rewritten from the events");
        assertNull(summary.getRestriction());
    }

    @Test
    void aSummaryEditedByHandCannotMoveTheRestrictionPointer() throws Exception
    {
        // An approver types an admin rule's number, and a candidate, into the summary.
        Records edited = this.unapproved.withSummary(new Records.Summary(true, "9.9", true, restriction(2)));

        this.resync.afterHandSave(handSave(this.unapproved, edited));

        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        verify(this.readRestriction, never()).remove(any(), any());
        assertEquals(new Records.Summary(false, null, false, restriction(STORED)), stored().getSummary(),
            "derived fields recomputed, pointer kept as stored before the hand save");
    }

    @Test
    void anApprovedPagesSummaryEditedByHandCannotMoveTheRestrictionPointer() throws Exception
    {
        Records approved = this.unapproved.withEvents(List.of(event(ApprovalAction.ENTER, 0),
            event(ApprovalAction.APPROVE, 1).toBuilder().toVersion("1.1").build()));
        // The approver types an admin rule's number into the summary of an approved page.
        Records edited = approved.withSummary(new Records.Summary(true, null, false, restriction(2)));
        when(this.readRestriction.remove(PAGE, restriction(STORED))).thenReturn(null);

        this.resync.afterHandSave(handSave(approved, edited));

        verify(this.readRestriction).remove(PAGE, restriction(STORED));
        verify(this.readRestriction, never()).remove(PAGE, restriction(2));
    }

    @Test
    void anApproversChangeOfTheApproversLeavesTheRestriction() throws Exception
    {
        savedBySpaceAdmin(false);
        Records.Rule everyone = new Records.Rule(List.of("edit"), List.of("XWiki.XWikiAllGroup"), List.of(), true);

        this.resync.afterHandSave(handSave(this.unapproved, this.unapproved.withRules(List.of(everyone))));

        // An approver may change who approves, but the view allow outranks rules set higher up: not theirs to widen.
        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        assertEquals(restriction(STORED), stored().getSummary().getRestriction());
    }

    @Test
    void aRestrictionMissingFromAnUnapprovedPageIsWritten() throws Exception
    {
        savedBySpaceAdmin(true);
        Records lifted = this.unapproved.withSummary(Records.Summary.EMPTY);
        Records edited = lifted.withEvents(List.of(event(ApprovalAction.ENTER, 0).toBuilder().comment("x").build()));
        when(this.readRestriction.write(eq(PAGE), eq(CREATOR), any(), any())).thenReturn(restriction(8));

        this.resync.afterHandSave(handSave(lifted, edited));

        assertEquals(restriction(8), stored().getSummary().getRestriction());
    }

    /**
     * Makes the user who saves the child an admin of the page's space, or not.
     */
    private void savedBySpaceAdmin(boolean admin)
    {
        DocumentReference user = new DocumentReference(TestClasses.WIKI, "XWiki", "Saver");
        this.oldcore.getXWikiContext().setUserReference(user);
        when(this.oldcore.getMockAuthorizationManager().hasAccess(Right.ADMIN, user, PAGE.getLastSpaceReference()))
            .thenReturn(admin);
    }

    @Test
    void aChildOfAPageNotUnderApprovalIsLeftAlone() throws Exception
    {
        Records leftover = Records.none().withEvents(List.of(ApprovalEvent.builder(ApprovalAction.ENTER).number(0)
            .version("1.1", new Date(1000L)).build())).withRules(List.of(APPROVERS));

        this.resync.afterHandSave(handSave(leftover, leftover.withRules(List.of())));

        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    private static ApprovalEvent event(ApprovalAction action, int number)
    {
        return ApprovalEvent.builder(action).number(number).version("1.1", D11).build();
    }

    /**
     * Saves the child as a hand edit made it, and returns it with its stored records as its original document.
     */
    private XWikiDocument handSave(Records before, Records after) throws Exception
    {
        XWikiDocument original = new XWikiDocument(CHILD);
        this.mapper.write(original, Records.none(), before, HISTORY, this.oldcore.getXWikiContext());
        original.setNew(false);
        XWikiDocument saved = new XWikiDocument(CHILD);
        this.mapper.write(saved, Records.none(), after, HISTORY, this.oldcore.getXWikiContext());
        this.oldcore.getSpyXWiki().saveDocument(saved, this.oldcore.getXWikiContext());
        saved.setOriginalDocument(original);
        return saved;
    }

    private Records stored() throws Exception
    {
        return this.mapper.read(this.oldcore.getSpyXWiki().getDocument(CHILD, this.oldcore.getXWikiContext()));
    }
}
