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

import java.sql.Timestamp;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import javax.inject.Named;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.xwiki.bridge.event.DocumentUpdatingEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalReferences;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.PageMover;
import org.xwiki.contrib.pageapproval.internal.ReadRestriction;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.RecordsChange;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.contrib.pageapproval.internal.WriteMode;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.job.Request;
import org.xwiki.job.event.JobFinishedEvent;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.refactoring.event.DocumentCopyingEvent;
import org.xwiki.refactoring.event.DocumentRenamedEvent;
import org.xwiki.refactoring.event.DocumentRenamingEvent;
import org.xwiki.refactoring.job.CopyRequest;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.xwiki.contrib.pageapproval.internal.TestClasses.restriction;

/**
 * Unit tests for {@link ApprovalsMoveListener}.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
class ApprovalsMoveListenerTest
{
    private static final DocumentReference SOURCE = new DocumentReference("xwiki", List.of("Demandes", "F1"), "WebHome");

    private static final DocumentReference TARGET = new DocumentReference("xwiki", List.of("Archive", "F1"), "WebHome");

    private static final DocumentReference SOURCE_CHILD =
        new DocumentReference("xwiki", List.of("Demandes", "F1"), "Approvals");

    private static final DocumentReference TARGET_CHILD =
        new DocumentReference("xwiki", List.of("Archive", "F1"), "Approvals");

    private static final DocumentReference ALICE = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final DocumentReference SUPERADMIN = new DocumentReference("xwiki", "XWiki", "superadmin");

    private static final DocumentReference CREATOR = new DocumentReference("xwiki", "XWiki", "Alice");

    private static final Date D11 = new Date(1_790_000_000_000L);

    private static final List<VersionInfo> HISTORY = List.of(new VersionInfo("1.1", D11));

    private static final Records.Rule APPROVERS =
        new Records.Rule(List.of("edit"), List.of("XWiki.Approvers"), List.of(), true);

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    private boolean declared;

    @InjectMockComponents
    private ApprovalsMoveListener listener;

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

    @MockComponent
    @Named(JoblessRenames.NAME)
    private JoblessRenames joblessRenames;

    @MockComponent
    private CheckedSaves checkedSaves;

    private final AtomicReference<Records> targetUpdate = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception
    {
        XWikiDocument page = new XWikiDocument(TARGET);
        page.setCreatorReference(CREATOR);
        when(this.pageStates.page(TARGET)).thenReturn(page);
        when(this.pageStates.history(any())).thenReturn(HISTORY);
        when(this.approvalRecords.load(any())).thenReturn(Records.none());
        // Records the tests load were written by the extension unless a test says otherwise, so their restriction counts.
        when(this.approvalRecords.leftoverRestriction(any(), any()))
            .thenAnswer(invocation -> ((Records) invocation.getArgument(1)).getSummary().getRestriction());
        when(this.approvalRecords.withLock(any(), any(), any())).thenAnswer(
            invocation -> ((Callable<?>) invocation.getArgument(2)).call());
        // Applies a change to the target's records as loaded, keeps the change's output, and returns the records as
        // the store would: every event numbered in order.
        when(this.approvalRecords.update(eq(TARGET), any(), eq(WriteMode.REPORT), anyString())).thenAnswer(
            invocation -> {
                Records current = this.approvalRecords.load(TARGET);
                Records next = ((RecordsChange) invocation.getArgument(1)).apply(current);
                this.targetUpdate.set(next);
                return next.withEvents(numbered(next));
            });
    }

    @Test
    void aPageUnderApprovalCannotBecomeTerminal() throws Exception
    {
        when(this.pageStates.state(SOURCE)).thenReturn(state(own(false)));
        DocumentReference terminal = new DocumentReference("xwiki", "Archive", "F1");

        assertTrue(renaming(SOURCE, terminal));
        assertFalse(renaming(SOURCE, TARGET), "a move to a non-terminal reference goes ahead");
    }

    @Test
    void aPageNotUnderApprovalMayBecomeTerminal() throws Exception
    {
        when(this.pageStates.state(SOURCE)).thenReturn(state(Records.none()));

        assertFalse(renaming(SOURCE, new DocumentReference("xwiki", "Archive", "F1")));
    }

    @Test
    void theChildMovesWithThePage() throws Exception
    {
        when(this.approvalRecords.load(SOURCE)).thenReturn(own(true));

        moved();

        verify(this.pageMover).move(SOURCE_CHILD, TARGET_CHILD);
        verify(this.readRestriction, never()).write(any(), any(), any(), any());
    }

    @Test
    void aRenameMadeWithoutAJobCarriesTheRecordsAtTheTargetsCreation() throws Exception
    {
        when(this.approvalRecords.load(SOURCE)).thenReturn(own(true));
        XWikiDocument target = new XWikiDocument(TARGET);
        when(this.joblessRenames.renamedFrom(target)).thenReturn(SOURCE);

        this.listener.onEvent(new org.xwiki.bridge.event.DocumentCreatedEvent(TARGET), target, null);

        verify(this.pageMover).move(SOURCE_CHILD, TARGET_CHILD);

        // A creation that is no rename moves nothing.
        XWikiDocument created = new XWikiDocument(SOURCE);
        this.listener.onEvent(new org.xwiki.bridge.event.DocumentCreatedEvent(SOURCE), created, null);
        verify(this.pageMover).move(any(), any());
    }

    @Test
    void aRenameMadeWithoutAJobOntoATerminalReferenceLeavesTheRecords() throws Exception
    {
        when(this.approvalRecords.load(SOURCE)).thenReturn(own(true));
        DocumentReference terminal = new DocumentReference("xwiki", List.of("Archive", "F1"), "Notes");
        XWikiDocument created = new XWikiDocument(terminal);
        when(this.pageStates.page(terminal)).thenReturn(created);
        when(this.joblessRenames.renamedFrom(created)).thenReturn(SOURCE);

        this.listener.onEvent(new org.xwiki.bridge.event.DocumentCreatedEvent(terminal), created, null);

        // Such a rename cannot be refused, and leaves the records at the old reference.
        verify(this.pageMover, never()).move(any(), any());
        verify(this.approvalRecords, never()).update(any(), any(), any(), any());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void theRecordsAreMergedIntoALeftoverChildWhoseRestrictionGoesFirst() throws Exception
    {
        Records own = own(true).withSummary(new Records.Summary(true, null, false, null));
        when(this.approvalRecords.load(SOURCE)).thenReturn(own);
        Records leftover = leftover().withSummary(new Records.Summary(false, null, false, restriction(4)));
        when(this.approvalRecords.load(TARGET)).thenReturn(leftover);

        moved();

        InOrder order = inOrder(this.readRestriction, this.approvalRecords, this.pageMover);
        order.verify(this.readRestriction).remove(TARGET, restriction(4));
        order.verify(this.approvalRecords).update(eq(TARGET), any(), eq(WriteMode.REPORT), anyString());
        order.verify(this.pageMover).delete(SOURCE_CHILD);
        verify(this.pageMover, never()).move(any(), any());
        Records merged = this.targetUpdate.get();
        assertEquals(List.of(ApprovalAction.ENTER, ApprovalAction.ENTER, ApprovalAction.APPROVE),
            merged.getEvents().stream().map(ApprovalEvent::getAction).toList(), "appended after the leftover's");
        assertEquals(List.of(-1, -1), merged.getEvents().subList(1, 3).stream().map(ApprovalEvent::getNumber)
            .toList(), "appended as new events");
        assertEquals(own.getSummary(), merged.getSummary());
        assertEquals(own.getRules(), merged.getRules());
        assertTrue(ApprovalStateCalculator.compute(HISTORY, numbered(merged)).isUnderApproval());
    }

    @Test
    void anUnapprovedPagesRestrictionMovesOnceTheMoveJobHasFinished() throws Exception
    {
        Records own = own(false).withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));
        when(this.approvalRecords.load(SOURCE)).thenReturn(own);
        Job job = mock(Job.class);
        Request request = mock(Request.class);
        when(request.getId()).thenReturn(List.of("refactoring", "move", "1"));
        when(job.getRequest()).thenReturn(request);
        when(this.jobContext.getCurrentJob()).thenReturn(job);

        moved();

        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        // The job moved the child itself or this listener did: the target now holds the records.
        when(this.approvalRecords.load(TARGET)).thenReturn(own);
        when(this.readRestriction.write(TARGET, CREATOR, own.getRules(), restriction(3))).thenReturn(restriction(6));

        this.listener.onEvent(new JobFinishedEvent(List.of("refactoring", "move", "1"), "refactoring/move", request),
            null, null);

        verify(this.readRestriction).write(TARGET, CREATOR, own.getRules(), restriction(3));
        verify(this.readRestriction).remove(SOURCE, restriction(3));
        assertEquals(restriction(6), this.targetUpdate.get().getSummary().getRestriction());
    }

    @Test
    void outsideAJobTheRestrictionMovesAtOnce() throws Exception
    {
        Records own = own(false).withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));
        when(this.approvalRecords.load(SOURCE)).thenReturn(own);
        when(this.approvalRecords.load(TARGET)).thenReturn(Records.none(), own);

        moved();

        verify(this.readRestriction).write(TARGET, CREATOR, own.getRules(), restriction(3));
    }

    @Test
    void aPageNotUnderApprovalMovedOntoALeftoverLosesTheLeftoversRestriction() throws Exception
    {
        when(this.approvalRecords.load(TARGET))
            .thenReturn(leftover().withSummary(new Records.Summary(false, null, false, restriction(4))));

        moved();

        verify(this.readRestriction).remove(TARGET, restriction(4));
        verify(this.pageMover, never()).move(any(), any());
        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        // No records of the page's own replace the leftover's summary, which must stop naming the removed rule: oldcore
        // could reuse its number for an admin's rule, which a later approval would then lift.
        assertNull(this.targetUpdate.get().getSummary().getRestriction());
    }

    @Test
    void aHandMadeLeftoverNamesNoRuleToRemove() throws Exception
    {
        when(this.approvalRecords.load(TARGET))
            .thenReturn(leftover().withSummary(new Records.Summary(false, null, false, restriction(4))));
        // A child the extension did not write: its summary could name an admin's rule.
        doReturn(null).when(this.approvalRecords).leftoverRestriction(eq(TARGET), any());

        moved();

        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void aPageHoldingRecordsCannotBeCopiedOrRenamedOntoAnApprovalsPage() throws Exception
    {
        DocumentReference forged = new DocumentReference("xwiki", List.of("Archive", "F1"), "Notes");
        CopyRequest request = request(forged);
        XWikiDocument withEvents = holding(forged, ApprovalReferences.EVENT_CLASS);
        when(this.pageStates.page(forged)).thenReturn(withEvents);

        assertTrue(copying(forged, TARGET_CHILD, request));
        assertTrue(renaming(forged, TARGET_CHILD, request));
        assertFalse(copying(forged, new DocumentReference("xwiki", List.of("Archive", "F1"), "Other"), request),
            "another name is not refused");

        // A summary alone counts: it names the rule the extension lifts.
        XWikiDocument withSummary = holding(forged, ApprovalReferences.SUMMARY_CLASS);
        when(this.pageStates.page(forged)).thenReturn(withSummary);
        assertTrue(copying(forged, TARGET_CHILD, request));

        XWikiDocument plain = new XWikiDocument(forged);
        when(this.pageStates.page(forged)).thenReturn(plain);
        assertFalse(copying(forged, TARGET_CHILD, request), "a page holding no records may take the name");

        // Removed objects leave null slots behind them: they are not records.
        XWikiDocument emptied = holding(forged, ApprovalReferences.EVENT_CLASS);
        emptied.removeXObjects(ApprovalReferences.EVENT_CLASS);
        when(this.pageStates.page(forged)).thenReturn(emptied);
        assertFalse(copying(forged, TARGET_CHILD, request), "a page whose records were removed may take the name");
    }

    @Test
    void anApprovalsChildIsCopiedOrMovedOnlyWithItsPage() throws Exception
    {
        XWikiDocument child = holding(SOURCE_CHILD, ApprovalReferences.EVENT_CLASS);
        when(this.pageStates.page(SOURCE_CHILD)).thenReturn(child);
        DocumentReference above = new DocumentReference("xwiki", "Demandes", "WebHome");

        assertTrue(copying(SOURCE_CHILD, TARGET_CHILD, request(SOURCE_CHILD)), "the child alone");
        assertTrue(copying(SOURCE_CHILD, TARGET_CHILD, null), "no request to read");
        assertTrue(copying(SOURCE_CHILD, TARGET_CHILD, request(above)), "a page above it, without its children");
        assertTrue(copying(SOURCE_CHILD, TARGET_CHILD,
            deep(request(new DocumentReference("xwiki", List.of("Autre", "F1"), "WebHome")))), "another page");

        assertFalse(copying(SOURCE_CHILD, TARGET_CHILD, deep(request(SOURCE))));
        assertFalse(renaming(SOURCE_CHILD, TARGET_CHILD, deep(request(SOURCE))));
        assertFalse(copying(SOURCE_CHILD, TARGET_CHILD, request(SOURCE)), "the page itself, listed");
        assertFalse(copying(SOURCE_CHILD, TARGET_CHILD, deep(request(above))), "a page above it, with children");
        assertFalse(copying(SOURCE_CHILD, TARGET_CHILD, request(new SpaceReference("xwiki", "Demandes"))));
    }

    @Test
    void approvalObjectsRenamedOntoAnApprovalsPageWithoutAJobAreRemoved() throws Exception
    {
        DocumentReference forged = new DocumentReference("xwiki", List.of("Archive", "F1"), "Notes");

        assertFalse(keepsRecords(created(ALICE, forged)));

        verify(this.pageMover, never()).move(any(), any());
        assertEquals("Removed the approval objects of [xwiki:Archive.F1.Approvals], renamed from"
            + " [xwiki:Archive.F1.Notes] by [xwiki:XWiki.Alice].", this.logCapture.getMessage(0));
    }

    @Test
    void approvalObjectsCopiedOntoAnApprovalsPageWithoutAJobAreRemoved() throws Exception
    {
        // A script's $xwiki.copyDocument: no user save event, no copying event, no deletion to match.
        assertFalse(keepsRecords(created(ALICE, null)));

        assertEquals("Removed the approval objects of [xwiki:Archive.F1.Approvals], created without a check by"
            + " [xwiki:XWiki.Alice].", this.logCapture.getMessage(0));
    }

    @Test
    void approvalObjectsTheExtensionWroteOrAnAdminOrAJobBringsAreKept() throws Exception
    {
        assertTrue(keepsRecords(created(SUPERADMIN, null)), "a child the extension wrote, restored for instance");

        when(this.oldcore.getMockAuthorizationManager().hasAccess(Right.ADMIN, ALICE,
            TARGET_CHILD.getLastSpaceReference())).thenReturn(true);
        assertTrue(keepsRecords(created(ALICE, null)), "an admin of the space, importing for instance");

        when(this.oldcore.getMockAuthorizationManager().hasAccess(Right.ADMIN, ALICE,
            TARGET_CHILD.getLastSpaceReference())).thenReturn(false);
        Job job = mock(Job.class);
        when(job.getRequest()).thenReturn(new CopyRequest());
        when(this.jobContext.getCurrentJob()).thenReturn(job);
        assertTrue(keepsRecords(created(ALICE, null)), "a copy job, whose copies were checked before it saved");
    }

    @Test
    void anAdminRunningANonAdminsScriptDoesNotVouchForTheRecords() throws Exception
    {
        when(this.oldcore.getMockAuthorizationManager().hasAccess(Right.ADMIN, ALICE,
            TARGET_CHILD.getLastSpaceReference())).thenReturn(true);
        XWikiDocument script = new XWikiDocument(new DocumentReference("xwiki", "Archive", "Script"));
        script.setContentAuthorReference(new DocumentReference("xwiki", "XWiki", "Bob"));
        this.oldcore.getXWikiContext().put(XWikiDocument.CKEY_SDOC, script);

        assertFalse(keepsRecords(created(ALICE, null)));
        assertEquals("Removed the approval objects of [xwiki:Archive.F1.Approvals], created without a check by"
            + " [xwiki:XWiki.Alice].", this.logCapture.getMessage(0));
    }

    @Test
    void aRenameWithoutAJobCannotReplaceAChildOrPlantRecordsInAnApprovalsPage()
    {
        // $xwiki.getDocument('Archive.F1.Mine').rename(child): edit right on the child is enough to overwrite it.
        XWikiDocument child = records(holding(TARGET_CHILD, ApprovalReferences.EVENT_CLASS), SUPERADMIN);
        XWikiDocument mine = records(new XWikiDocument(TARGET_CHILD), ALICE);
        assertTrue(replacing(child, mine).isCanceled(), "the child of a page under approval taken away");
        assertEquals("Refused a save of [xwiki:Archive.F1.Approvals] changing its approval objects without a"
            + " hand-save check, by [xwiki:XWiki.Alice].", this.logCapture.getMessage(0));

        XWikiDocument copies = child.clone();
        copies.setCreatorReference(ALICE);
        assertTrue(replacing(child, copies).isCanceled(), "exact copies of the child's records in its place");

        XWikiDocument plain = records(new XWikiDocument(TARGET_CHILD), CREATOR);
        XWikiDocument forged = records(holding(TARGET_CHILD, ApprovalReferences.EVENT_CLASS), ALICE);
        forged.setCreationDate(new Date(D11.getTime() + 1000));
        assertTrue(replacing(plain, forged).isCanceled(), "forged records in place of a page holding none");

        // Both pages saved by the same user within the same second: creator and creation date match.
        XWikiDocument sameSecond = records(holding(TARGET_CHILD, ApprovalReferences.EVENT_CLASS), CREATOR);
        assertTrue(replacing(plain, sameSecond).isCanceled(), "forged records from a page made in the same second");
        this.logCapture.ignoreAllMessages();
    }

    @Test
    void anEditOrATrustedReplacementOfAnApprovalsPageIsLeftAlone()
    {
        // A page someone made, edited by hand: ApprovalsChangeListener checked the save and marked it.
        XWikiDocument handMade = records(holding(TARGET_CHILD, ApprovalReferences.EVENT_CLASS), CREATOR);
        XWikiDocument edited = handMade.clone();
        edited.removeXObjects(ApprovalReferences.EVENT_CLASS);
        when(this.checkedSaves.consume(edited)).thenReturn(true);
        assertFalse(replacing(handMade, edited).isCanceled(), "a hand save, left to ApprovalsChangeListener");

        // An unchecked save leaving the approval objects alone, a rename updating the child's parent field for
        // instance; the stored creation date may come back as a Timestamp.
        XWikiDocument reparented = handMade.clone();
        reparented.setCreationDate(new Timestamp(D11.getTime()));
        reparented.setParent("Archive.F2.WebHome");
        assertFalse(replacing(handMade, reparented).isCanceled(), "an unchecked save that changes no records");

        XWikiDocument child = records(holding(TARGET_CHILD, ApprovalReferences.EVENT_CLASS), SUPERADMIN);

        XWikiDocument mine = records(new XWikiDocument(TARGET_CHILD), ALICE);
        when(this.oldcore.getMockAuthorizationManager().hasAccess(Right.ADMIN, ALICE,
            TARGET_CHILD.getLastSpaceReference())).thenReturn(true);
        assertFalse(replacing(child, mine).isCanceled(), "an admin of the space");

        when(this.oldcore.getMockAuthorizationManager().hasAccess(Right.ADMIN, ALICE,
            TARGET_CHILD.getLastSpaceReference())).thenReturn(false);
        when(this.writeMarker.isWriting()).thenReturn(true);
        assertFalse(replacing(child, mine).isCanceled(), "the extension's own write");
    }

    private static XWikiDocument records(XWikiDocument document, DocumentReference creator)
    {
        document.setCreatorReference(creator);
        document.setCreationDate(D11);
        document.setNew(false);
        return document;
    }

    /**
     * Saves {@code saved} over {@code original} as a rename made without a move job does from XWiki 17.10.13: the
     * updating event, with the replaced page as the original, comes before the replaced page is deleted.
     */
    private DocumentUpdatingEvent replacing(XWikiDocument original, XWikiDocument saved)
    {
        this.oldcore.getXWikiContext().setUserReference(ALICE);
        saved.setOriginalDocument(original);
        DocumentUpdatingEvent event = new DocumentUpdatingEvent(TARGET_CHILD);
        this.listener.onEvent(event, saved, null);
        return event;
    }

    /**
     * Creates {@code <Archive.F1>.Approvals} holding an enter event and a summary, by a route no user save event or
     * job event reports, as the context user Alice, and runs the listener on its creation.
     *
     * @return the page as stored afterwards
     */
    private XWikiDocument created(DocumentReference creator, DocumentReference renamedFrom) throws Exception
    {
        XWikiContext xcontext = this.oldcore.getXWikiContext();
        if (!this.declared) {
            TestClasses.declare(this.oldcore);
            this.declared = true;
        }
        xcontext.setUserReference(ALICE);
        doAnswer(invocation -> ((Callable<?>) invocation.getArgument(0)).call()).when(this.writeMarker).run(any());
        XWikiDocument created = holding(TARGET_CHILD, ApprovalReferences.EVENT_CLASS);
        BaseObject summary = new BaseObject();
        summary.setXClassReference(ApprovalReferences.SUMMARY_CLASS);
        created.addXObject(summary);
        created.setCreatorReference(creator);
        this.oldcore.getSpyXWiki().saveDocument(created, xcontext);
        when(this.joblessRenames.renamedFrom(created)).thenReturn(renamedFrom);

        this.listener.onEvent(new org.xwiki.bridge.event.DocumentCreatedEvent(TARGET_CHILD), created, null);

        return this.oldcore.getSpyXWiki().getDocument(TARGET_CHILD, xcontext);
    }

    private static boolean keepsRecords(XWikiDocument stored)
    {
        return stored.getXObjects(ApprovalReferences.EVENT_CLASS).stream().anyMatch(Objects::nonNull)
            && stored.getXObject(ApprovalReferences.SUMMARY_CLASS) != null;
    }

    @Test
    void theJobsMoveOfAChildOntoAnExistingOneIsCancelledSoThePageMerges() throws Exception
    {
        when(this.pageStates.state(SOURCE)).thenReturn(state(own(false)));
        XWikiDocument leftover = new XWikiDocument(TARGET_CHILD);
        when(this.pageStates.page(TARGET_CHILD)).thenReturn(leftover);

        assertTrue(renaming(SOURCE_CHILD, TARGET_CHILD));

        when(this.pageStates.page(TARGET_CHILD)).thenReturn(null);
        assertFalse(renaming(SOURCE_CHILD, TARGET_CHILD), "onto no child, the job moves it");
    }

    @Test
    void recordsTheJobAlreadyMovedAreLeftInPlace() throws Exception
    {
        // An admin's move with children: the job moved the child before the page's event.
        Records own = own(false).withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));
        when(this.approvalRecords.load(TARGET)).thenReturn(own);

        moved();

        verify(this.pageMover, never()).move(any(), any());
        verify(this.pageMover, never()).delete(any());
        verify(this.readRestriction, never()).remove(eq(TARGET), any());
        verify(this.readRestriction).write(TARGET, CREATOR, own.getRules(), restriction(3));
    }

    @Test
    void anApprovedPageWhoseRecordsTheJobMovedNeedsNothing() throws Exception
    {
        when(this.approvalRecords.load(TARGET)).thenReturn(own(true));

        moved();

        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @ParameterizedTest(name = "lifted at the target: {0}")
    @ValueSource(booleans = { true, false })
    void aPageApprovedWhileTheJobRanLosesItsRestrictionInsteadOfGettingANewOne(boolean lifted) throws Exception
    {
        Records own = own(false).withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));
        when(this.approvalRecords.load(SOURCE)).thenReturn(own);
        Request request = mock(Request.class);
        when(request.getId()).thenReturn(List.of("move", "2"));
        Job job = mock(Job.class);
        when(job.getRequest()).thenReturn(request);
        when(this.jobContext.getCurrentJob()).thenReturn(job);
        moved();
        // Approved during the job: the approval's own removal found nothing and cleared the summary's number.
        when(this.approvalRecords.load(TARGET)).thenReturn(own(true));
        // Not lifted when the object at the target's number is not the restriction.
        when(this.readRestriction.remove(TARGET, restriction(3))).thenReturn(lifted ? null : restriction(3));

        this.listener.onEvent(new JobFinishedEvent(List.of("move", "2"), "refactoring/move", request), null, null);

        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        verify(this.readRestriction).remove(TARGET, restriction(3));
        verify(this.readRestriction).remove(SOURCE, restriction(3));
        assertEquals(lifted ? null : restriction(3), this.targetUpdate.get().getSummary().getRestriction(),
            "kept when not lifted, so that a later approval tries again");
    }

    @Test
    void aJobWithNoIdSettlesTheRestrictionAtOnce() throws Exception
    {
        Records own = own(false).withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));
        when(this.approvalRecords.load(SOURCE)).thenReturn(own);
        when(this.approvalRecords.load(TARGET)).thenReturn(Records.none(), own);
        when(this.jobContext.getCurrentJob()).thenReturn(mock(Job.class));

        moved();

        verify(this.readRestriction).write(TARGET, CREATOR, own.getRules(), restriction(3));
    }

    @Test
    void aTerminalPageMovedOntoALeftoverRemovesItsRestrictionAndMovesNoRecords() throws Exception
    {
        DocumentReference terminal = new DocumentReference("xwiki", List.of("Demandes", "F1"), "Notes");
        when(this.approvalRecords.load(TARGET)).thenReturn(leftover().withSummary(
            new Records.Summary(false, null, false, restriction(4))));
        // Kept when the object at its number is not the restriction, so that a later removal tries again.
        when(this.readRestriction.remove(TARGET, restriction(4))).thenReturn(restriction(4));

        this.listener.onEvent(new DocumentRenamedEvent(terminal, TARGET), null, null);

        // The deleted page's rule does not close the moved page; a terminal page has no records.
        verify(this.readRestriction).remove(TARGET, restriction(4));
        verify(this.pageMover, never()).move(any(), any());
        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        // The leftover's summary names what the removal returned, and nothing else of it changes.
        assertEquals(restriction(4), this.targetUpdate.get().getSummary().getRestriction());
        assertEquals(leftover().getEvents(), this.targetUpdate.get().getEvents());
    }

    @Test
    void aLeftoverRestrictionThatCannotBeRemovedDoesNotStopTheRecordsFollowingThePage() throws Exception
    {
        Records own = own(false).withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));
        when(this.approvalRecords.load(SOURCE)).thenReturn(own);
        when(this.approvalRecords.load(TARGET))
            .thenReturn(leftover().withSummary(new Records.Summary(false, null, false, restriction(4))));
        when(this.readRestriction.remove(TARGET, restriction(4))).thenThrow(new RuntimeException("save failed"));

        moved();

        // The records are merged all the same, and the restriction follows them.
        verify(this.approvalRecords).update(eq(TARGET), any(), eq(WriteMode.REPORT),
            eq("Moved the approval records of " + SOURCE));
        verify(this.pageMover).delete(SOURCE_CHILD);
        verify(this.readRestriction).write(eq(TARGET), eq(CREATOR), any(), any());
        assertEquals("Failed to remove the read restriction a deleted page left at [xwiki:Archive.F1.WebHome].",
            this.logCapture.getMessage(0));
    }

    @Test
    void aSourceChildThatCannotBeDeletedAfterTheMergeDoesNotStopTheRestriction() throws Exception
    {
        Records own = own(false).withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));
        when(this.approvalRecords.load(SOURCE)).thenReturn(own);
        when(this.approvalRecords.load(TARGET)).thenReturn(leftover());
        doThrow(new RuntimeException("delete failed")).when(this.pageMover).delete(SOURCE_CHILD);

        moved();

        // The merged records are at the target, so the unapproved page gets its read restriction there.
        verify(this.readRestriction).write(eq(TARGET), eq(CREATOR), any(), any());
        assertEquals("Failed to delete [xwiki:Demandes.F1.Approvals] after merging its records into"
            + " [xwiki:Archive.F1.Approvals].", this.logCapture.getMessage(0));
    }

    @Test
    void aSourceRestrictionThatCannotBeRemovedDoesNotStopTheSummaryNamingTheNewOne() throws Exception
    {
        Records own = own(false).withSummary(Records.Summary.EMPTY.withRestriction(restriction(3)));
        when(this.approvalRecords.load(SOURCE)).thenReturn(own);
        when(this.approvalRecords.load(TARGET)).thenReturn(Records.none(), own);
        when(this.readRestriction.write(TARGET, CREATOR, own.getRules(), restriction(3))).thenReturn(restriction(6));
        when(this.readRestriction.remove(SOURCE, restriction(3))).thenThrow(new RuntimeException("save failed"));

        moved();

        // Otherwise the summary keeps the source's number and names no rule at the target.
        assertEquals(restriction(6), this.targetUpdate.get().getSummary().getRestriction());
        assertEquals("Failed to remove the read restriction of [xwiki:Demandes.F1.WebHome] after moving it to"
            + " [xwiki:Archive.F1.WebHome].", this.logCapture.getMessage(0));
    }

    @Test
    void aMoveOntoATerminalReferenceTouchesNoRecords() throws Exception
    {
        DocumentReference terminal = new DocumentReference("xwiki", List.of("Archive", "F1"), "Notes");
        XWikiDocument terminalPage = new XWikiDocument(terminal);
        when(this.pageStates.page(terminal)).thenReturn(terminalPage);

        this.listener.onEvent(new DocumentRenamedEvent(SOURCE, terminal), null, null);

        verify(this.approvalRecords, never()).load(any());
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void theExtensionsOwnMovesAreIgnored() throws Exception
    {
        when(this.writeMarker.isWriting()).thenReturn(true);
        when(this.approvalRecords.load(SOURCE)).thenReturn(own(true));

        moved();
        assertFalse(renaming(SOURCE, new DocumentReference("xwiki", "Archive", "F1")));

        verify(this.pageMover, never()).move(any(), any());
    }

    private void moved()
    {
        this.listener.onEvent(new DocumentRenamedEvent(SOURCE, TARGET), null, null);
    }

    private boolean renaming(DocumentReference source, DocumentReference target)
    {
        return renaming(source, target, null);
    }

    private boolean renaming(DocumentReference source, DocumentReference target, CopyRequest request)
    {
        DocumentRenamingEvent event = new DocumentRenamingEvent(source, target);
        this.listener.onEvent(event, null, request);
        return event.isCanceled();
    }

    /**
     * @return whether the copy job's copy was cancelled; the job passes its request as the event's data
     */
    private boolean copying(DocumentReference source, DocumentReference target, CopyRequest request)
    {
        DocumentCopyingEvent event = new DocumentCopyingEvent(source, target);
        this.listener.onEvent(event, null, request);
        return event.isCanceled();
    }

    private static CopyRequest request(EntityReference entity)
    {
        CopyRequest request = new CopyRequest();
        request.setEntityReferences(List.of(entity));
        request.setDeep(false);
        return request;
    }

    private static CopyRequest deep(CopyRequest request)
    {
        request.setDeep(true);
        return request;
    }

    private static XWikiDocument holding(DocumentReference reference, LocalDocumentReference xclass)
    {
        XWikiDocument document = new XWikiDocument(reference);
        BaseObject object = new BaseObject();
        object.setXClassReference(xclass);
        document.addXObject(object);
        return document;
    }

    private static Records own(boolean approved)
    {
        List<ApprovalEvent> events = approved
            ? List.of(event(ApprovalAction.ENTER, 0, D11), event(ApprovalAction.APPROVE, 1, D11).toBuilder()
                .toVersion("1.1").build())
            : List.of(event(ApprovalAction.ENTER, 0, D11));
        return Records.existing().withEvents(events).withRules(List.of(APPROVERS));
    }

    private static Records leftover()
    {
        return Records.existing().withEvents(List.of(event(ApprovalAction.ENTER, 0, new Date(1000L))))
            .withRules(List.of(APPROVERS));
    }

    private static ApprovalEvent event(ApprovalAction action, int number, Date versionDate)
    {
        return ApprovalEvent.builder(action).number(number).version("1.1", versionDate).build();
    }

    private static ApprovalState state(Records records)
    {
        return ApprovalStateCalculator.compute(HISTORY, records.getEvents());
    }

    /**
     * The merged events as the store numbers them, in order.
     */
    private static List<ApprovalEvent> numbered(Records records)
    {
        List<ApprovalEvent> events = new java.util.ArrayList<>();
        for (int index = 0; index < records.getEvents().size(); index++) {
            events.add(records.getEvents().get(index).toBuilder().number(index).build());
        }
        return events;
    }

    @Test
    void receivesRenamesCreationsAndJobEnds()
    {
        assertTrue(listensTo(new DocumentRenamingEvent(SOURCE, TARGET)));
        assertTrue(listensTo(new DocumentCopyingEvent(SOURCE, TARGET)));
        assertTrue(listensTo(new DocumentRenamedEvent(SOURCE, TARGET)));
        // A rename made without a job shows only as the target's creation.
        assertTrue(listensTo(new org.xwiki.bridge.event.DocumentCreatedEvent(TARGET)));
        assertTrue(listensTo(new JobFinishedEvent(List.of("refactoring", "move", "1"), "refactoring/move", null)));
    }

    /**
     * @return whether the listener receives the event: a listener gets only the events it registered
     */
    private boolean listensTo(org.xwiki.observation.event.Event event)
    {
        return this.listener.getEvents().stream().anyMatch(registered -> registered.matches(event));
    }
}
