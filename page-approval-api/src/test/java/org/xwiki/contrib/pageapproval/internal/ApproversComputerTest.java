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
package org.xwiki.contrib.pageapproval.internal;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ApproversComputer}: the default group, the one matching resolver, and every
 * case that leaves the page with no group.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
class ApproversComputerTest
{
    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final DocumentReference FICHE_CLASS =
        new DocumentReference(TestClasses.WIKI, "Demandes", "FicheClass");

    private static final DocumentReference OTHER_CLASS =
        new DocumentReference(TestClasses.WIKI, "Demandes", "OtherClass");

    private static final DocumentReference DEFAULT_GROUP =
        new DocumentReference(TestClasses.WIKI, "XWiki", "DefaultApprovers");

    private static final DocumentReference OWNER_GROUP = new DocumentReference(TestClasses.WIKI, "XWiki", "Owners");

    private static final DocumentReference NOT_A_GROUP = new DocumentReference(TestClasses.WIKI, "XWiki", "Alice");

    private static final DocumentReference SOURCE =
        new DocumentReference(TestClasses.WIKI, List.of("XWiki", "PageApproval"), "ApprovalConfiguration");

    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private ApproversComputer computer;

    @MockComponent
    private ApprovalConfiguration configuration;

    @MockComponent
    private ResolverRunner runner;

    private XWikiDocument page;

    @BeforeEach
    void setUp() throws Exception
    {
        save(DEFAULT_GROUP, ApprovalReferences.GROUPS_CLASS);
        save(OWNER_GROUP, ApprovalReferences.GROUPS_CLASS);
        save(NOT_A_GROUP, null);
        this.page = new XWikiDocument(PAGE);
        this.page.addXObject(object(FICHE_CLASS));
        when(this.configuration.getResolverTimeout()).thenReturn(TIMEOUT);
        when(this.configuration.getDefaultApproversGroup()).thenReturn(DEFAULT_GROUP);
        when(this.configuration.getResolvers()).thenReturn(List.of(resolver(OTHER_CLASS)));
    }

    @Test
    void thePageGetsTheDefaultGroupWhenNoResolverApplies()
    {
        assertEquals(Optional.of(DEFAULT_GROUP), this.computer.compute(this.page));

        verify(this.runner, never()).run(any(), any(), any());
    }

    @Test
    void anUnsetDefaultGroupLeavesNone()
    {
        when(this.configuration.getDefaultApproversGroup()).thenReturn(null);

        assertEquals(Optional.empty(), this.computer.compute(this.page));

        assertEquals("No approvers group for [xwiki:Demandes.Fiche1.WebHome]: no resolver applies and no default "
            + "group is set.", this.logCapture.getMessage(0));
    }

    @Test
    void aDefaultThatIsNotAnExistingGroupLeavesNone()
    {
        when(this.configuration.getDefaultApproversGroup()).thenReturn(NOT_A_GROUP);
        assertEquals(Optional.empty(), this.computer.compute(this.page));

        DocumentReference missing = new DocumentReference(TestClasses.WIKI, "XWiki", "Missing");
        when(this.configuration.getDefaultApproversGroup()).thenReturn(missing);
        assertEquals(Optional.empty(), this.computer.compute(this.page));

        assertEquals("No approvers group for [xwiki:Demandes.Fiche1.WebHome]: [xwiki:XWiki.Alice] is not an "
            + "existing group.", this.logCapture.getMessage(0));
        assertEquals("No approvers group for [xwiki:Demandes.Fiche1.WebHome]: [xwiki:XWiki.Missing] is not an "
            + "existing group.", this.logCapture.getMessage(1));
    }

    @Test
    void theMatchingResolverGivesTheGroup()
    {
        ResolverDefinition fiche = resolver(FICHE_CLASS);
        when(this.configuration.getResolvers()).thenReturn(List.of(resolver(OTHER_CLASS), fiche));
        when(this.runner.run(fiche, PAGE, TIMEOUT)).thenReturn(Optional.of(OWNER_GROUP));

        assertEquals(Optional.of(OWNER_GROUP), this.computer.compute(this.page));
    }

    @Test
    void aResolverThatFailsOrGivesANonGroupLeavesNone()
    {
        ResolverDefinition fiche = resolver(FICHE_CLASS);
        when(this.configuration.getResolvers()).thenReturn(List.of(fiche));
        when(this.runner.run(fiche, PAGE, TIMEOUT)).thenReturn(Optional.empty());
        assertEquals(Optional.empty(), this.computer.compute(this.page));

        when(this.runner.run(fiche, PAGE, TIMEOUT)).thenReturn(Optional.of(NOT_A_GROUP));
        assertEquals(Optional.empty(), this.computer.compute(this.page));

        // A resolver failure is logged by the runner; the default group is never the fallback.
        assertEquals("No approvers group for [xwiki:Demandes.Fiche1.WebHome]: [xwiki:XWiki.Alice] is not an "
            + "existing group.", this.logCapture.getMessage(0));
        verify(this.configuration, never()).getDefaultApproversGroup();
    }

    @Test
    void aPageMatchedByTwoResolversGetsNone()
    {
        this.page.addXObject(object(OTHER_CLASS));
        when(this.configuration.getResolvers()).thenReturn(List.of(resolver(OTHER_CLASS), resolver(FICHE_CLASS)));

        assertEquals(Optional.empty(), this.computer.compute(this.page));

        verify(this.runner, never()).run(any(), any(), any());
        verify(this.configuration, never()).getDefaultApproversGroup();
        assertEquals(true, this.logCapture.getMessage(0)
            .startsWith("No approvers group for [xwiki:Demandes.Fiche1.WebHome]: it is matched by several resolvers"));
    }

    private void save(DocumentReference reference, org.xwiki.model.reference.EntityReference type) throws Exception
    {
        XWikiDocument document = new XWikiDocument(reference);
        if (type != null) {
            BaseObject object = new BaseObject();
            object.setXClassReference(type);
            document.addXObject(object);
        }
        this.oldcore.getSpyXWiki().saveDocument(document, this.oldcore.getXWikiContext());
    }

    private static BaseObject object(DocumentReference type)
    {
        BaseObject object = new BaseObject();
        object.setXClassReference(type);
        return object;
    }

    private static ResolverDefinition resolver(DocumentReference type)
    {
        return new ResolverDefinition(type, "velocity", "", SOURCE, SOURCE);
    }
}
