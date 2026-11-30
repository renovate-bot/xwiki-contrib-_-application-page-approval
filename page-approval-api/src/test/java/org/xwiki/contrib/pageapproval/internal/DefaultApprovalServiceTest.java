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

import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.contrib.pageapproval.ApprovalStatus;
import org.xwiki.contrib.pageapproval.PageArchive;
import org.xwiki.contrib.pageapproval.VersionApproval;
import org.xwiki.contrib.pageapproval.VersionStatus;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.ContextualAuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the read methods of {@link DefaultApprovalService}.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
class DefaultApprovalServiceTest
{
    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final DocumentReference CHILD =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "Approvals");

    private static final DocumentReference BOB = new DocumentReference(TestClasses.WIKI, "XWiki", "Bob");

    private static final Date D1 = new Date(1_790_000_000_000L);

    private static final Date D9 = new Date(1_790_000_900_000L);

    private static final Date D10 = new Date(1_790_001_000_000L);

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private DefaultApprovalService service;

    @MockComponent
    private ContextualAuthorizationManager authorization;

    @MockComponent
    private ApprovalRecords approvalRecords;

    @MockComponent
    private VersionHistory versionHistory;

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.ERROR);

    @BeforeEach
    void setUp() throws Exception
    {
        this.oldcore.getSpyXWiki().saveDocument(new XWikiDocument(PAGE), this.oldcore.getXWikiContext());
        when(this.authorization.hasAccess(Right.VIEW, PAGE)).thenReturn(true);
        when(this.versionHistory.get(any())).thenReturn(List.of(new VersionInfo("1.1", D1),
            new VersionInfo("1.9", D9), new VersionInfo("1.10", D10)));
        List<ApprovalEvent> events = List.of(
            ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", D1).build(),
            ApprovalEvent.builder(ApprovalAction.APPROVE).number(1).version("1.9", D9).toVersion("1.9").user(BOB)
                .date(D9).comment("ok").build(),
            ApprovalEvent.builder(ApprovalAction.ARCHIVE).number(2).user(BOB).date(D10).comment("obsolete").build());
        List<Records.Rule> rules = List.of(
            new Records.Rule(List.of("edit"), List.of("XWiki.Approvers"), List.of("XWiki.Carol"), true),
            new Records.Rule(List.of("delete"), List.of("XWiki.XWikiAllGroup"), List.of(), false),
            new Records.Rule(List.of("edit"), List.of(), List.of(), true));
        when(this.approvalRecords.load(PAGE))
            .thenReturn(new Records(true, events, Records.Summary.EMPTY, rules, true));
    }

    @Test
    void readsTheDerivedState()
    {
        assertTrue(this.service.isUnderApproval(PAGE));
        assertEquals("1.9", this.service.getLatestApprovedVersion(PAGE));
        assertEquals("1.9", this.service.getDefaultVersion(PAGE));
        assertEquals(ApprovalStatus.DRAFT, this.service.getVersionStatus(PAGE, "1.10"));
        List<VersionStatus> statuses = this.service.getVersionStatuses(PAGE);
        assertEquals(List.of("1.1", "1.9", "1.10"),
            statuses.stream().map(VersionStatus::getVersion).collect(Collectors.toList()), "history order");
        assertEquals(List.of(ApprovalStatus.DRAFT, ApprovalStatus.APPROVED, ApprovalStatus.DRAFT),
            statuses.stream().map(VersionStatus::getStatus).collect(Collectors.toList()));
        assertEquals(D9, statuses.get(1).getDate());
        assertEquals(BOB, statuses.get(1).getUser(), "the approver gave 1.9 its status");
        assertEquals(D9, statuses.get(1).getActionDate());
        assertEquals("1.9", statuses.get(1).getApprovedVersion());
        assertNull(statuses.get(2).getUser(), "no event decided the draft 1.10");
        assertNull(statuses.get(2).getActionDate());
        assertNull(statuses.get(2).getApprovedVersion());

        VersionApproval approval = this.service.getApproval(PAGE, "1.9");
        assertEquals("1.9", approval.getApprovedVersion());
        assertEquals(BOB, approval.getApprover());
        assertEquals("ok", approval.getComment());
        assertNull(this.service.getApproval(PAGE, "1.10"));

        PageArchive archive = this.service.getArchive(PAGE);
        assertEquals(BOB, archive.getUser());
        assertEquals(D10, archive.getDate());
        assertEquals("obsolete", archive.getComment());
    }

    @Test
    void coveredVersionNamesTheApprovalCoveringIt() throws Exception
    {
        List<ApprovalEvent> events = List.of(
            ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", D1).build(),
            ApprovalEvent.builder(ApprovalAction.APPROVE).number(1).version("1.9", D9).toVersion("1.10").user(BOB)
                .date(D9).build());
        when(this.approvalRecords.load(PAGE))
            .thenReturn(new Records(true, events, Records.Summary.EMPTY, List.of(), true));

        VersionStatus covered = this.service.getVersionStatuses(PAGE).get(2);
        assertEquals("1.10", covered.getVersion());
        assertEquals(ApprovalStatus.APPROVED, covered.getStatus());
        assertEquals(BOB, covered.getUser());
        assertEquals(D9, covered.getActionDate(), "the date of the approval, not of the covered version");
        assertEquals("1.9", covered.getApprovedVersion());
    }

    @Test
    void withdrawnCandidateNamesTheVersionThatSupersededIt() throws Exception
    {
        loadEvents(ApprovalEvent.supersededComment("1.10"));

        VersionStatus withdrawn = this.service.getVersionStatuses(PAGE).get(1);
        assertEquals(ApprovalStatus.DRAFT, withdrawn.getStatus());
        assertEquals("1.10", withdrawn.getSupersedingVersion());
        assertEquals(BOB, withdrawn.getUser(), "the user of the reject event: the newer version's submitter");
        assertNull(this.service.getVersionStatuses(PAGE).get(2).getSupersedingVersion(), "1.10 is the candidate");
    }

    @Test
    void rejectionNamingNoLaterVersionIsNoWithdrawal() throws Exception
    {
        // An approver's own wording, and an earlier version, which no submission of it could have withdrawn 1.9 for.
        for (String comment : List.of("superseded by the new procedure", "superseded by 1.1", "superseded by ",
            "Superseded by 1.10")) {
            loadEvents(comment);
            assertNull(this.service.getVersionStatuses(PAGE).get(1).getSupersedingVersion(), comment);
        }
    }

    /**
     * Loads events where 1.9 was submitted, then rejected with the given comment while 1.10 was submitted.
     */
    private void loadEvents(String rejectComment) throws Exception
    {
        List<ApprovalEvent> events = List.of(
            ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", D1).build(),
            ApprovalEvent.builder(ApprovalAction.SUBMIT).number(1).version("1.9", D9).user(BOB).date(D9).build(),
            ApprovalEvent.builder(ApprovalAction.REJECT).number(2).version("1.9", D9).user(BOB).date(D10)
                .comment(rejectComment).build(),
            ApprovalEvent.builder(ApprovalAction.SUBMIT).number(3).version("1.10", D10).user(BOB).date(D10).build());
        when(this.approvalRecords.load(PAGE))
            .thenReturn(new Records(true, events, Records.Summary.EMPTY, List.of(), true));
    }

    @Test
    void approversAreTheGroupsAndUsersOfAnEditRuleNamingSomeone()
    {
        assertEquals(List.of(new DocumentReference(TestClasses.WIKI, "XWiki", "Approvers"),
            new DocumentReference(TestClasses.WIKI, "XWiki", "Carol")), this.service.getApproversGroups(PAGE));
    }

    @Test
    void approverMeansEditRightOnTheChild()
    {
        when(this.authorization.hasAccess(Right.EDIT, CHILD)).thenReturn(true);
        assertTrue(this.service.isApprover(PAGE));

        when(this.authorization.hasAccess(Right.EDIT, CHILD)).thenReturn(false);
        assertFalse(this.service.isApprover(PAGE));
    }

    @Test
    void referenceNamingATranslationReadsThePage()
    {
        assertTrue(this.service.isUnderApproval(new DocumentReference(PAGE, Locale.FRENCH)));
        assertEquals("1.9", this.service.getDefaultVersion(new DocumentReference(PAGE, Locale.FRENCH)));
    }

    @Test
    void leftoverRulesOfAPageNotUnderApprovalMakeNoApprover() throws Exception
    {
        // A previous page's records: its enter event names a version date this page's history does not have.
        List<ApprovalEvent> leftover =
            List.of(ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", new Date(1000L)).build());
        when(this.approvalRecords.load(PAGE)).thenReturn(new Records(true, leftover, Records.Summary.EMPTY,
            List.of(new Records.Rule(List.of("edit"), List.of("XWiki.OldApprovers"), List.of(), true)), true));
        when(this.authorization.hasAccess(Right.EDIT, CHILD)).thenReturn(true);

        assertFalse(this.service.isUnderApproval(PAGE));
        assertFalse(this.service.isApprover(PAGE));
        assertTrue(this.service.getApproversGroups(PAGE).isEmpty());
    }

    @Test
    void unreadableStateIsLoggedAndReadsAsNothing() throws Exception
    {
        when(this.versionHistory.get(any())).thenThrow(new XWikiException());

        assertFalse(this.service.isUnderApproval(PAGE));
        assertEquals("Failed to read the approval state of [xwiki:Demandes.Fiche1.WebHome].",
            this.logCapture.getMessage(0));
    }

    @Test
    void pageTheUserCannotViewReadsAsNothing()
    {
        when(this.authorization.hasAccess(Right.VIEW, PAGE)).thenReturn(false);
        when(this.authorization.hasAccess(Right.EDIT, CHILD)).thenReturn(true);

        assertFalse(this.service.isUnderApproval(PAGE));
        assertNull(this.service.getVersionStatus(PAGE, "1.9"));
        assertTrue(this.service.getVersionStatuses(PAGE).isEmpty());
        assertNull(this.service.getApproval(PAGE, "1.9"));
        assertNull(this.service.getLatestApprovedVersion(PAGE));
        assertNull(this.service.getDefaultVersion(PAGE));
        assertFalse(this.service.isApprover(PAGE));
        assertTrue(this.service.getApproversGroups(PAGE).isEmpty());
        assertNull(this.service.getArchive(PAGE));
    }

    @Test
    void pageNotUnderApprovalHasNoStatusesAndItsCurrentVersionAsDefault() throws Exception
    {
        when(this.approvalRecords.load(PAGE)).thenReturn(Records.none());

        assertFalse(this.service.isUnderApproval(PAGE));
        assertTrue(this.service.getVersionStatuses(PAGE).isEmpty());
        assertEquals(this.oldcore.getSpyXWiki().getDocument(PAGE, this.oldcore.getXWikiContext()).getVersion(),
            this.service.getDefaultVersion(PAGE));
        assertTrue(this.service.getApproversGroups(PAGE).isEmpty());
        // A page with no Approvals child is answered without reading its archive.
        verify(this.versionHistory, never()).get(any());
    }
}
