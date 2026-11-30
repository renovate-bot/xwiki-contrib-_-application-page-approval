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
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.pageapproval.ApprovalException;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.xwiki.contrib.pageapproval.internal.TestClasses.restriction;

/**
 * Unit tests for {@link ApprovalEntry}, over the real records store.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
@ComponentList({ApprovalRecords.class, RecordsMapper.class, ApprovalWriteMarker.class})
class ApprovalEntryTest
{
    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final DocumentReference CHILD =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "Approvals");

    private static final DocumentReference CREATOR = new DocumentReference(TestClasses.WIKI, "XWiki", "Alice");

    private static final DocumentReference ADMIN = new DocumentReference(TestClasses.WIKI, "XWiki", "Admin");

    private static final DocumentReference GROUP = new DocumentReference(TestClasses.WIKI, "XWiki", "Approvers");

    private static final Date D11 = new Date(1_790_000_000_000L);

    private static final Records.Rule APPROVERS =
        new Records.Rule(List.of("edit"), List.of("XWiki.Approvers"), List.of(), true);

    private static final Records.Rule DELETE_DENIAL =
        new Records.Rule(List.of("delete"), List.of("XWiki.XWikiAllGroup"), List.of(), false);

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private ApprovalEntry entry;

    @MockComponent
    private ApproversComputer approversComputer;

    @MockComponent
    private ReadRestriction readRestriction;

    @MockComponent
    private VersionHistory versionHistory;

    private ApprovalRecords approvalRecords;

    private XWikiDocument page;

    @BeforeEach
    void setUp() throws Exception
    {
        TestClasses.declare(this.oldcore);
        this.approvalRecords = this.oldcore.getMocker().getInstance(ApprovalRecords.class);
        this.oldcore.getXWikiContext().setUserReference(ADMIN);
        this.page = new XWikiDocument(PAGE);
        this.page.setVersion("1.1");
        this.page.setDate(D11);
        this.page.setCreatorReference(CREATOR);
        when(this.versionHistory.get(any())).thenReturn(List.of(new VersionInfo("1.1", D11)));
        when(this.approversComputer.compute(this.page)).thenReturn(Optional.of(GROUP));
        when(this.readRestriction.write(eq(PAGE), eq(CREATOR), any(), any())).thenReturn(restriction(4));
    }

    @Test
    void aCreatedPageEntersAsARestrictedDraft() throws Exception
    {
        assertTrue(this.entry.enter(this.page, false));

        Records records = this.approvalRecords.load(PAGE);
        assertEquals(1, records.getEvents().size());
        ApprovalEvent enter = records.getEvents().get(0);
        assertEquals(ApprovalAction.ENTER, enter.getAction());
        assertEquals("1.1", enter.getVersionNumber());
        assertEquals(D11, enter.getVersionDate());
        assertEquals(ADMIN, enter.getUser());
        assertEquals(List.of(APPROVERS, DELETE_DENIAL), records.getRules());
        assertTrue(records.isHidden());
        assertEquals(new Records.Summary(false, null, false, restriction(4)), records.getSummary());
        verify(this.readRestriction).write(PAGE, CREATOR, List.of(APPROVERS, DELETE_DENIAL), null);
        // Entering writes the child and WebPreferences only: the page gets no version.
        verify(this.oldcore.getSpyXWiki(), never()).saveDocument(
            argThat(document -> PAGE.equals(document.getDocumentReference())), any(), anyBoolean(), any());
    }

    @Test
    void thePageTheJobEntersIsApprovedAsIsWithNoRestriction() throws Exception
    {
        assertTrue(this.entry.enter(this.page, true));

        Records records = this.approvalRecords.load(PAGE);
        assertEquals(List.of(ApprovalAction.ENTER, ApprovalAction.APPROVE),
            records.getEvents().stream().map(ApprovalEvent::getAction).collect(java.util.stream.Collectors.toList()));
        ApprovalEvent approve = records.getEvents().get(1);
        assertEquals("1.1", approve.getVersionNumber());
        assertEquals("1.1", approve.getToVersion());
        assertEquals(ADMIN, approve.getUser());
        assertEquals("Approved as is by the initialization job", approve.getComment());
        assertEquals(new Records.Summary(true, null, false, null), records.getSummary());
        assertEquals(List.of(APPROVERS, DELETE_DENIAL), records.getRules());
        assertTrue(records.isHidden());
        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void withNoGroupTheEditRuleNamesNoApprovers() throws Exception
    {
        when(this.approversComputer.compute(this.page)).thenReturn(Optional.empty());

        this.entry.enter(this.page, false);

        assertEquals(List.of(new Records.Rule(List.of("edit"), List.of("XWiki.PageApproval.NoApprovers"), List.of(), true),
            DELETE_DENIAL), this.approvalRecords.load(PAGE).getRules());
    }

    @Test
    void aLeftoverChildIsReusedWithItsRulesAndSummaryReplaced() throws Exception
    {
        seedLeftover();

        assertTrue(this.entry.enter(this.page, false));

        Records records = this.approvalRecords.load(PAGE);
        assertEquals(List.of(APPROVERS, DELETE_DENIAL), records.getRules());
        assertTrue(records.isHidden());
        // The leftover's enter and the page's own.
        assertEquals(2, records.getEvents().size());
        assertEquals(D11, records.getEvents().get(1).getVersionDate());
        // The leftover's restriction, named by its summary, is the one rewritten.
        verify(this.readRestriction).write(PAGE, CREATOR, List.of(APPROVERS, DELETE_DENIAL), restriction(3));
        assertEquals(new Records.Summary(false, null, false, restriction(4)), records.getSummary());
    }

    @Test
    void thePageTheJobEntersOverAnUnapprovedLeftoverLosesTheLeftoversRestriction() throws Exception
    {
        seedLeftover();
        when(this.readRestriction.remove(PAGE, restriction(3))).thenReturn(null);

        assertTrue(this.entry.enter(this.page, true));

        verify(this.readRestriction).remove(PAGE, restriction(3));
        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        Records records = this.approvalRecords.load(PAGE);
        assertEquals(List.of(APPROVERS, DELETE_DENIAL), records.getRules());
        assertTrue(records.isHidden());
        assertEquals(new Records.Summary(true, null, false, null), records.getSummary());
    }

    @Test
    void aHandMadeLeftoversRestrictionIsNotRewritten() throws Exception
    {
        seedHandMadeLeftover();
        when(this.readRestriction.write(PAGE, CREATOR, List.of(APPROVERS, DELETE_DENIAL), null))
            .thenReturn(restriction(4));

        assertTrue(this.entry.enter(this.page, false));

        // A new rule, not the one the summary names.
        verify(this.readRestriction).write(PAGE, CREATOR, List.of(APPROVERS, DELETE_DENIAL), null);
    }

    @Test
    void aHandMadeLeftoversRestrictionIsNotRemovedByTheJob() throws Exception
    {
        seedHandMadeLeftover();

        assertTrue(this.entry.enter(this.page, true));

        verify(this.readRestriction, never()).remove(any(), any());
    }

    /**
     * The leftover of {@link #seedLeftover()}, made by a user rather than the extension: its summary could name an
     * admin's rule.
     */
    private void seedHandMadeLeftover() throws Exception
    {
        seedLeftover();
        XWikiContext xcontext = this.oldcore.getXWikiContext();
        XWikiDocument child = this.oldcore.getSpyXWiki().getDocument(CHILD, xcontext).clone();
        child.setCreatorReference(CREATOR);
        this.oldcore.getSpyXWiki().saveDocument(child, xcontext);
    }

    @Test
    void aPageThatCameUnderApprovalMeanwhileIsLeftAsItIs() throws Exception
    {
        Records entered = Records.none().withEvent(
            ApprovalEvent.builder(ApprovalAction.ENTER).version("1.1", D11).user(CREATOR).date(D11).build());
        this.approvalRecords.update(PAGE, current -> entered.withRules(List.of(APPROVERS))
            .withSummary(Records.Summary.EMPTY.withRestriction(restriction(9))), WriteMode.REPORT, "seed");
        Records before = this.approvalRecords.load(PAGE);

        assertFalse(this.entry.enter(this.page, false));
        assertFalse(this.entry.enter(this.page, true));

        assertEquals(before.getEvents(), this.approvalRecords.load(PAGE).getEvents());
        assertEquals(before.getSummary(), this.approvalRecords.load(PAGE).getSummary());
        assertEquals(before.getRules(), this.approvalRecords.load(PAGE).getRules());
        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void theUnderApprovalCheckIsMadeUnderTheChildsLock() throws Exception
    {
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> entered = this.approvalRecords.withLock(PAGE, WriteMode.REPORT, () -> {
                // The job's entry, started while the listener holds the lock it is about to enter the page under.
                Future<Boolean> job = other.submit(() -> this.entry.enter(this.page, true));
                waitUntilWaitingForTheLock(job);
                this.approvalRecords.update(PAGE, current -> current.withEvent(ApprovalEvent.builder(ApprovalAction.ENTER)
                    .version("1.1", D11).user(CREATOR).date(D11).build()), WriteMode.REPORT, "listener");
                return job;
            });

            assertFalse(entered.get());
        } finally {
            other.shutdownNow();
        }
        assertEquals(1, this.approvalRecords.load(PAGE).getEvents().size());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void aFailedRecordsWriteAfterTheRestrictionLeavesThePageRestricted() throws Exception
    {
        doThrow(new XWikiException()).when(this.oldcore.getSpyXWiki()).saveDocument(
            argThat(document -> document != null && CHILD.equals(document.getDocumentReference())), anyString(),
            any(XWikiContext.class));

        assertThrows(ApprovalException.class, () -> this.entry.enter(this.page, false));

        verify(this.readRestriction).write(PAGE, CREATOR, List.of(APPROVERS, DELETE_DENIAL), null);
        verify(this.readRestriction, never()).remove(any(), any());
        assertFalse(this.approvalRecords.load(PAGE).exists());
    }

    @Test
    void aTerminalPageCannotEnter()
    {
        XWikiDocument terminal = new XWikiDocument(new DocumentReference(TestClasses.WIKI, "Demandes", "Fiche2"));

        assertThrows(IllegalArgumentException.class, () -> this.entry.enter(terminal, false));
        assertNull(this.oldcore.getDocuments().get(CHILD));
    }

    private static void waitUntilWaitingForTheLock(Future<Boolean> job) throws Exception
    {
        // The approvers are computed before the lock; then the entry parks on it, a timed wait.
        long deadline = System.currentTimeMillis() + 10_000;
        while (!job.isDone() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
            if (Thread.getAllStackTraces().entrySet().stream().anyMatch(entry -> entry.getKey().getState()
                == Thread.State.TIMED_WAITING && java.util.Arrays.stream(entry.getValue())
                    .anyMatch(frame -> frame.getMethodName().equals("tryLock")))) {
                return;
            }
        }
    }

    /**
     * A deleted page's child: an approvers rule of its own, an enter event matching nothing
     * in this page's history, and a read restriction its summary names.
     */
    private void seedLeftover() throws Exception
    {
        Records.Rule oldRule = new Records.Rule(List.of("edit"), List.of("XWiki.OldApprovers"), List.of(), true);
        ApprovalEvent oldEnter =
            ApprovalEvent.builder(ApprovalAction.ENTER).version("1.1", new Date(1000L)).user(CREATOR).build();
        this.approvalRecords.update(PAGE, current -> current.withEvent(oldEnter).withRules(List.of(oldRule))
            .withHidden(false).withSummary(Records.Summary.EMPTY.withRestriction(restriction(3))), WriteMode.REPORT,
            "seed");
        when(this.readRestriction.write(PAGE, CREATOR, List.of(APPROVERS, DELETE_DENIAL), restriction(3)))
            .thenReturn(restriction(4));
    }
}
