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
import java.util.Locale;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.PageMover;
import org.xwiki.contrib.pageapproval.internal.ReadRestriction;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.bridge.event.DocumentDeletingEvent;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.job.Request;
import org.xwiki.job.event.JobFinishedEvent;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.refactoring.job.DeleteRequest;
import org.xwiki.refactoring.job.MoveRequest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.xwiki.contrib.pageapproval.internal.TestClasses.restriction;

/**
 * Unit tests for {@link ApprovalsDeleteListener}.
 *
 * @version $Id$
 */
@OldcoreTest
class ApprovalsDeleteListenerTest
{
    private static final DocumentReference PAGE = new DocumentReference("xwiki", List.of("Demandes", "F1"), "WebHome");

    private static final DocumentReference CHILD =
        new DocumentReference("xwiki", List.of("Demandes", "F1"), "Approvals");

    private static final List<String> JOB_ID = List.of("refactoring", "delete", "1");

    private static final Date D11 = new Date(1_790_000_000_000L);

    private static final List<VersionInfo> HISTORY = List.of(new VersionInfo("1.1", D11));

    @InjectMockComponents
    private ApprovalsDeleteListener listener;

    @MockComponent
    private ApprovalRecords approvalRecords;

    @MockComponent
    private PageStates pageStates;

    @MockComponent
    private PageMover pageMover;

    @MockComponent
    private ReadRestriction readRestriction;

    @MockComponent
    private ApprovalWriteMarker writeMarker;

    @MockComponent
    private JobContext jobContext;

    private final Records own = Records.existing()
        .withEvents(List.of(ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", D11).build()))
        .withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.approvalRecords.withLock(any(), any(), any())).thenAnswer(
            invocation -> ((Callable<?>) invocation.getArgument(2)).call());
        when(this.pageStates.state(PAGE)).thenReturn(state(this.own));
        // Once the job has finished: the page is gone, its child still holds its records.
        when(this.approvalRecords.load(PAGE)).thenReturn(this.own);
    }

    @Test
    void aPageUnderApprovalLosesItsRecordsOnceItsDeleteJobHasFinished() throws Exception
    {
        runningJob(deleteRequest(JOB_ID));

        deleting(PAGE, Locale.ROOT);

        verify(this.pageMover, never()).delete(any());
        finished(List.of("refactoring", "delete", "2"));
        verify(this.pageMover, never()).delete(any());

        finished(JOB_ID);

        InOrder order = inOrder(this.readRestriction, this.pageMover);
        order.verify(this.readRestriction).remove(PAGE, restriction(3));
        order.verify(this.pageMover).delete(CHILD);
    }

    @Test
    void aMoveJobsDeletionsLeaveTheRecordsForTheTarget() throws Exception
    {
        MoveRequest request = mock(MoveRequest.class);
        when(request.getId()).thenReturn(JOB_ID);
        runningJob(request);

        deleting(PAGE, Locale.ROOT);
        finished(JOB_ID);

        verify(this.pageMover, never()).delete(any());
    }

    @Test
    void aDeletionOutsideAJobLeavesTheRecords() throws Exception
    {
        // A rename made without a move job: its target's creation carries the records from the source.
        deleting(PAGE, Locale.ROOT);
        finished(JOB_ID);

        verify(this.pageMover, never()).delete(any());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void aDeleteJobWithNoIdLeavesTheRecords() throws Exception
    {
        runningJob(deleteRequest(null));

        deleting(PAGE, Locale.ROOT);
        finished(null);

        verify(this.pageMover, never()).delete(any());
    }

    @Test
    void aTranslationsDeletionLeavesTheRecords() throws Exception
    {
        runningJob(deleteRequest(JOB_ID));

        deleting(PAGE, Locale.FRENCH);
        finished(JOB_ID);

        verify(this.pageMover, never()).delete(any());
    }

    @Test
    void aPageNotUnderApprovalKeepsWhatItsChildHolds() throws Exception
    {
        when(this.pageStates.state(PAGE)).thenReturn(state(Records.none()));
        runningJob(deleteRequest(JOB_ID));

        deleting(PAGE, Locale.ROOT);
        finished(JOB_ID);

        verify(this.pageMover, never()).delete(any());
    }

    @Test
    void aPageThatExistsAgainWhenTheJobEndsKeepsItsRecords() throws Exception
    {
        runningJob(deleteRequest(JOB_ID));

        deleting(PAGE, Locale.ROOT);
        // Built before the stubbing: a document's constructor calls oldcore components.
        XWikiDocument again = new XWikiDocument(PAGE);
        when(this.pageStates.page(PAGE)).thenReturn(again);
        finished(JOB_ID);

        verify(this.pageMover, never()).delete(any());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void recordsTheJobDeletedWithThePagesChildrenNeedNothing() throws Exception
    {
        runningJob(deleteRequest(JOB_ID));

        deleting(PAGE, Locale.ROOT);
        when(this.approvalRecords.load(PAGE)).thenReturn(Records.none());
        finished(JOB_ID);

        verify(this.pageMover, never()).delete(any());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void theExtensionsOwnDeletionsAreIgnored() throws Exception
    {
        when(this.writeMarker.isWriting()).thenReturn(true);
        runningJob(deleteRequest(JOB_ID));

        deleting(PAGE, Locale.ROOT);
        finished(JOB_ID);

        verify(this.pageMover, never()).delete(any());
    }

    @Test
    void receivesDeletionsAndJobEnds()
    {
        assertTrue(this.listener.getEvents().stream()
            .anyMatch(registered -> registered.matches(new DocumentDeletingEvent(PAGE))));
        assertTrue(this.listener.getEvents().stream().anyMatch(
            registered -> registered.matches(new JobFinishedEvent(JOB_ID, "refactoring/delete", null))));
    }

    private void runningJob(Request request)
    {
        Job job = mock(Job.class);
        when(job.getRequest()).thenReturn(request);
        when(this.jobContext.getCurrentJob()).thenReturn(job);
    }

    private static DeleteRequest deleteRequest(List<String> id)
    {
        DeleteRequest request = mock(DeleteRequest.class);
        when(request.getId()).thenReturn(id);
        return request;
    }

    /**
     * Fires the deletion event as XWiki does: a blank document as source, the deleted page as its original.
     */
    private void deleting(DocumentReference reference, Locale locale)
    {
        XWikiDocument page = new XWikiDocument(reference, locale);
        XWikiDocument blank = new XWikiDocument(reference);
        blank.setOriginalDocument(page);
        this.listener.onEvent(new DocumentDeletingEvent(reference), blank, null);
    }

    private void finished(List<String> jobId)
    {
        this.listener.onEvent(new JobFinishedEvent(jobId, "refactoring/delete", null), null, null);
    }

    private static ApprovalState state(Records records)
    {
        return ApprovalStateCalculator.compute(HISTORY, records.getEvents());
    }
}
