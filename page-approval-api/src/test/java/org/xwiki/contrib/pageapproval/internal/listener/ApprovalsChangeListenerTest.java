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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.RecordsMapper;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.bridge.event.DocumentUpdatedEvent;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.job.Request;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.observation.event.CancelableEvent;
import org.xwiki.refactoring.job.CopyRequest;
import org.xwiki.refactoring.job.DeleteRequest;
import org.xwiki.refactoring.job.MoveRequest;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.internal.event.UserCreatingDocumentEvent;
import com.xpn.xwiki.internal.event.UserUpdatingDocumentEvent;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.xwiki.contrib.pageapproval.internal.TestClasses.restriction;

/**
 * Unit tests for {@link ApprovalsChangeListener}: the hand saves of an {@code Approvals} child it refuses and
 * the ones it lets through.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
@ComponentList(RecordsMapper.class)
class ApprovalsChangeListenerTest
{
    private static final DocumentReference CHILD =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "Approvals");

    private static final Date D11 = new Date(1_790_000_000_000L);

    private static final List<VersionInfo> HISTORY =
        List.of(new VersionInfo("1.1", D11), new VersionInfo("1.2", new Date(1_790_000_100_000L)));

    private static final Records.Rule APPROVERS =
        new Records.Rule(List.of("edit"), List.of("XWiki.Approvers"), List.of(), true);

    private static final Records.Rule DELETE_DENIAL =
        new Records.Rule(List.of("delete"), List.of("XWiki.XWikiAllGroup"), List.of(), false);

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private ApprovalsChangeListener listener;

    @MockComponent
    private ApprovalWriteMarker writeMarker;

    @MockComponent
    private ApprovalsResync resync;

    @MockComponent
    private PageStates pageStates;

    @MockComponent
    private JobContext jobContext;

    @MockComponent
    private CheckedSaves checkedSaves;

    private RecordsMapper mapper;

    private Records underApproval;

    @BeforeEach
    void setUp() throws Exception
    {
        TestClasses.declare(this.oldcore);
        this.mapper = this.oldcore.getMocker().getInstance(RecordsMapper.class);
        // The parent's state is derived from the records given, against the page's history.
        when(this.pageStates.parentStateBefore(any(), any())).thenAnswer(
            invocation -> ApprovalStateCalculator.compute(HISTORY, ((Records) invocation.getArgument(1)).getEvents()));
        this.underApproval = Records.none().withEvents(List.of(enter("1.1", D11).toBuilder().number(0).build()))
            .withRules(List.of(APPROVERS, DELETE_DENIAL));
    }

    @Test
    void creatingAnApprovalsPageWithAnEnterEventIsRefused() throws Exception
    {
        XWikiDocument created = document(null, Records.none().withEvents(List.of(enter("1.1", D11))));

        assertTrue(save(new UserCreatingDocumentEvent(), created));
        verify(this.checkedSaves, never()).mark(any());
    }

    @Test
    void onlyTheHandSavesLetThroughAreMarkedAsChecked() throws Exception
    {
        XWikiDocument accepted = updating(this.underApproval, this.underApproval.withEvents(List.of(
            enter("1.1", D11).toBuilder().number(0).comment("entered at creation").build())));
        XWikiDocument refused = updating(this.underApproval, Records.none());

        assertFalse(save(accepted));
        assertTrue(save(refused));

        verify(this.checkedSaves).mark(accepted);
        verify(this.checkedSaves, never()).mark(refused);
    }

    @Test
    void addingAnEnterEventIsRefusedEvenOnALeftover() throws Exception
    {
        // A deleted page's leftover: its enter event names a date the page's history does not have.
        Records leftover = Records.none().withEvents(List.of(enter("1.1", new Date(1000L)).toBuilder().number(0)
            .build())).withRules(List.of(APPROVERS));

        assertTrue(save(updating(leftover, withEvent(leftover, enter("1.1", D11)))));
    }

    @Test
    void editingALeftoversEnterEventToMatchThePageIsRefused() throws Exception
    {
        Records leftover = Records.none().withEvents(List.of(enter("1.1", new Date(1000L)).toBuilder().number(0)
            .build())).withRules(List.of(APPROVERS));

        // Same object number, but now naming the page's first version: that would put the page under approval.
        assertTrue(save(updating(leftover, leftover.withEvents(List.of(enter("1.1", D11).toBuilder().number(0)
            .build())))));
    }

    @Test
    void recordsWhosePageCannotBeReadAreNotChangedByHand() throws Exception
    {
        doThrow(new XWikiException()).when(this.pageStates).parentStateBefore(any(), any());

        assertTrue(save(updating(this.underApproval, this.underApproval.withRules(List.of(DELETE_DENIAL)))));
    }

    @Test
    void removingOrAlteringTheCurrentEnterEventIsRefused() throws Exception
    {
        assertTrue(save(updating(this.underApproval, this.underApproval.withEvents(List.of()))));
        assertTrue(save(updating(this.underApproval, this.underApproval.withEvents(
            List.of(enter("1.2", D11).toBuilder().number(0).build())))));
    }

    @Test
    void theCurrentEnterReadBackWithinTheSameSecondIsNotAnAlteration() throws Exception
    {
        // A store that keeps milliseconds, or one that drops them: the same version date to the second.
        Records reread = this.underApproval.withEvents(List.of(enter("1.1", new Date(D11.getTime() + 400))
            .toBuilder().number(0).build()));

        assertFalse(save(updating(this.underApproval, reread)));
    }

    @Test
    void anEditRuleNamingNoOneIsRefused() throws Exception
    {
        Records.Rule nobody = new Records.Rule(List.of("edit"), List.of(), List.of(), true);

        assertTrue(save(updating(this.underApproval, this.underApproval.withRules(List.of(nobody, DELETE_DENIAL)))));
        assertTrue(save(updating(this.underApproval, this.underApproval.withRules(List.of(DELETE_DENIAL)))));
    }

    @Test
    void changingTheDeleteDenialOrGrantingDeleteIsRefused() throws Exception
    {
        Records.Rule grant = new Records.Rule(List.of("delete"), List.of(), List.of("XWiki.Bob"), true);
        Records.Rule otherDenial = new Records.Rule(List.of("delete"), List.of("XWiki.Others"), List.of(), false);

        assertTrue(save(updating(this.underApproval, this.underApproval.withRules(List.of(APPROVERS)))));
        assertTrue(save(updating(this.underApproval, this.underApproval.withRules(List.of(APPROVERS,
            otherDenial)))));
        assertTrue(save(updating(this.underApproval, this.underApproval.withRules(List.of(APPROVERS,
            DELETE_DENIAL, grant)))));
    }

    @Test
    void theRestrictionASummaryNamesCannotBeSetOrChangedByHand() throws Exception
    {
        // A hand-made summary on any page named Approvals, naming an admin's WebPreferences rule.
        Records summaryOnly = Records.none().withSummary(Records.Summary.EMPTY.withRestriction(restriction(0)));
        assertTrue(save(new UserCreatingDocumentEvent(), document(null, summaryOnly)));

        // On the child of a page under approval, whoever edits it.
        Records restricted = this.underApproval.withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));
        assertTrue(save(updating(restricted,
            restricted.withSummary(Records.Summary.EMPTY.withRestriction(restriction(0))))));
        assertTrue(save(updating(restricted, restricted.withSummary(Records.Summary.EMPTY))));

        assertFalse(save(updating(restricted, restricted)), "left as it was, it is accepted");
    }

    @Test
    void otherHandEditsOfTheChildAreAccepted() throws Exception
    {
        Records.Rule otherApprovers = new Records.Rule(List.of("edit"), List.of("XWiki.Others"), List.of(), true);
        Records commented = this.underApproval.withEvents(List.of(enter("1.1", D11).toBuilder().number(0)
            .comment("entered at creation").build()));

        assertFalse(save(updating(this.underApproval, commented)));
        assertFalse(save(updating(this.underApproval, this.underApproval.withRules(List.of(otherApprovers,
            DELETE_DENIAL)))));
    }

    @Test
    void anApprovalsPageOfAPageNotUnderApprovalIsLeftAlone() throws Exception
    {
        Records leftover = Records.none().withEvents(List.of(enter("1.1", new Date(1000L)).toBuilder().number(0)
            .build())).withRules(List.of(APPROVERS, DELETE_DENIAL));

        assertFalse(save(updating(leftover, leftover.withRules(List.of()))));
    }

    @Test
    void aCopyOrMoveJobsSaveOfTheChildIsNoHandSave() throws Exception
    {
        // XWiki 17.10.13 runs a job's copies and renames through the user save events (XWIKI-24747).
        for (Request request : List.of(new CopyRequest(), new MoveRequest())) {
            runningJob(request);

            assertFalse(save(new UserCreatingDocumentEvent(),
                document(null, Records.none().withEvents(List.of(enter("1.1", D11))))), request.toString());
            assertFalse(save(new UserUpdatingDocumentEvent(),
                updating(Records.none(), Records.none().withEvents(List.of(enter("1.1", D11))))), request.toString());
        }
    }

    @Test
    void anotherJobsSaveIsStillAHandSave() throws Exception
    {
        runningJob(new DeleteRequest());

        assertTrue(save(new UserCreatingDocumentEvent(),
            document(null, Records.none().withEvents(List.of(enter("1.1", D11))))));
    }

    @Test
    void theExtensionsOwnWritesAreNotChecked() throws Exception
    {
        when(this.writeMarker.isWriting()).thenReturn(true);

        assertFalse(save(new UserCreatingDocumentEvent(),
            document(null, Records.none().withEvents(List.of(enter("1.1", D11))))));
        this.listener.onEvent(new DocumentUpdatedEvent(CHILD), document(null, this.underApproval),
            this.oldcore.getXWikiContext());
        verify(this.resync, never()).afterHandSave(any());
    }

    @Test
    void anAcceptedHandSaveIsFollowed() throws Exception
    {
        XWikiDocument saved = updating(this.underApproval, this.underApproval);

        this.listener.onEvent(new DocumentUpdatedEvent(CHILD), saved, this.oldcore.getXWikiContext());

        verify(this.resync).afterHandSave(saved);
    }

    private void runningJob(Request request)
    {
        Job job = mock(Job.class);
        when(job.getRequest()).thenReturn(request);
        when(this.jobContext.getCurrentJob()).thenReturn(job);
    }

    private static ApprovalEvent enter(String version, Date date)
    {
        return ApprovalEvent.builder(ApprovalAction.ENTER).version(version, date).build();
    }

    private static Records withEvent(Records records, ApprovalEvent event)
    {
        List<ApprovalEvent> events = new ArrayList<>(records.getEvents());
        events.add(event);
        return records.withEvents(events);
    }

    /**
     * The child as saved by hand: the new records, with the stored ones as its original document.
     */
    private XWikiDocument updating(Records before, Records after) throws Exception
    {
        return document(document(null, before), after);
    }

    private XWikiDocument document(XWikiDocument original, Records records) throws Exception
    {
        XWikiDocument document = new XWikiDocument(CHILD);
        this.mapper.write(document, Records.none(), records, HISTORY, this.oldcore.getXWikiContext());
        if (original != null) {
            document.setNew(false);
            original.setNew(false);
            document.setOriginalDocument(original);
        }
        return document;
    }

    private boolean save(XWikiDocument saved)
    {
        return save(new UserUpdatingDocumentEvent(), saved);
    }

    /**
     * @return whether the hand save was refused
     */
    private boolean save(CancelableEvent event, XWikiDocument saved)
    {
        this.listener.onEvent(event, saved, this.oldcore.getXWikiContext());
        return event.isCanceled();
    }

    @Test
    void receivesHandSavesAndUpdates()
    {
        assertTrue(listensTo(new UserCreatingDocumentEvent()));
        assertTrue(listensTo(new UserUpdatingDocumentEvent()));
        assertTrue(listensTo(new DocumentUpdatedEvent(CHILD)));
    }

    /**
     * @return whether the listener receives the event: a listener gets only the events it registered
     */
    private boolean listensTo(org.xwiki.observation.event.Event event)
    {
        return this.listener.getEvents().stream().anyMatch(registered -> registered.matches(event));
    }
}
