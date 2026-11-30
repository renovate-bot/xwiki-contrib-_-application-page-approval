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
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.bridge.event.DocumentCreatedEvent;
import org.xwiki.bridge.event.DocumentUpdatingEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalReferences;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.PageMover;
import org.xwiki.contrib.pageapproval.internal.ReadRestriction;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.contrib.pageapproval.internal.WriteMode;
import org.xwiki.component.annotation.Component;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.job.event.JobFinishedEvent;
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.CancelableEvent;
import org.xwiki.observation.event.Event;
import org.xwiki.refactoring.event.DocumentCopyingEvent;
import org.xwiki.refactoring.event.DocumentRenamedEvent;
import org.xwiki.refactoring.event.DocumentRenamingEvent;
import org.xwiki.refactoring.job.AbstractCopyOrMoveRequest;
import org.xwiki.refactoring.job.EntityRequest;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;

/**
 * Keeps a moved page's approval records and read restriction with it. Before a page is moved, a move
 * that would make a page under approval terminal is cancelled, since a terminal page has neither a child for its
 * records nor a {@code WebPreferences} of its own. Once a page is moved: a deleted page's
 * leftover restriction at the target is removed first, whatever the moved page's state; then the page's
 * {@code Approvals} child follows it, moved when the target has none and merged into a leftover one otherwise; and an
 * unapproved page's read restriction is written at the target, and removed from the source, once the move job has
 * finished, since a move with children moves {@code WebPreferences} itself in an order not relied on. A rename made
 * without a job notifies no rename event; it is recognized at the target's creation ({@link JoblessRenames}) and
 * handled the same way, at once, though nothing can refuse it when its target is terminal.
 *
 * @version $Id$
 */
// It coordinates the records, the read restriction and the move job, each with its own types.
@SuppressWarnings("checkstyle:ClassFanOutComplexity")
@Component
@Named(ApprovalsMoveListener.NAME)
@Singleton
public class ApprovalsMoveListener extends AbstractEventListener
{
    /**
     * The listener's name.
     */
    public static final String NAME = "org.xwiki.contrib.pageapproval.internal.listener.ApprovalsMoveListener";

    private static final String APPROVALS = "Approvals";

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private PageStates pageStates;

    @Inject
    private PageMover pageMover;

    @Inject
    private ReadRestriction readRestriction;

    @Inject
    private ApprovalWriteMarker writeMarker;

    @Inject
    private JobContext jobContext;

    @Inject
    @Named(JoblessRenames.NAME)
    private JoblessRenames joblessRenames;

    @Inject
    private CheckedSaves checkedSaves;

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private AuthorizationManager authorizationManager;

    @Inject
    private Logger logger;

    /**
     * The restrictions to settle when a move job finishes, by job id.
     */
    private final Map<List<String>, List<PendingMove>> pending = new ConcurrentHashMap<>();

    /**
     * Listens to page moves and to the end of jobs.
     */
    public ApprovalsMoveListener()
    {
        super(NAME, new DocumentRenamingEvent(), new DocumentCopyingEvent(), new DocumentRenamedEvent(),
            new DocumentCreatedEvent(), new DocumentUpdatingEvent(), new JobFinishedEvent());
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        if (event instanceof JobFinishedEvent) {
            settle(((JobFinishedEvent) event).getJobId());
        } else if (!this.writeMarker.isWriting()) {
            if (event instanceof DocumentCopyingEvent) {
                DocumentCopyingEvent copying = (DocumentCopyingEvent) event;
                refuseRecordsWithoutTheirPage(copying, copying.getSourceReference(), copying.getTargetReference(),
                    data);
            } else if (event instanceof DocumentRenamingEvent) {
                renaming((DocumentRenamingEvent) event, data);
            } else if (event instanceof DocumentCreatedEvent) {
                created((XWikiDocument) source);
            } else if (event instanceof DocumentUpdatingEvent) {
                refuseUncheckedRecords((DocumentUpdatingEvent) event, (XWikiDocument) source);
            } else {
                DocumentRenamedEvent renamed = (DocumentRenamedEvent) event;
                moved(renamed.getSourceReference(), renamed.getTargetReference());
            }
        }
    }

    private void renaming(DocumentRenamingEvent renaming, Object data)
    {
        DocumentReference source = renaming.getSourceReference();
        DocumentReference target = renaming.getTargetReference();
        if (refuseRecordsWithoutTheirPage(renaming, source, target, data)) {
            return;
        }
        if (APPROVALS.equals(source.getName())) {
            refuseOverwritingAChild(renaming, source, target);
        } else {
            refuseTerminalTarget(renaming, source, target);
        }
    }

    /**
     * Handles a page's creation by a rename made without a move job, which fires no renaming event.
     */
    private void created(XWikiDocument created)
    {
        DocumentReference renamedFrom = this.joblessRenames.renamedFrom(created);
        if (APPROVALS.equals(created.getDocumentReference().getName())
            && (renamedFrom == null || !APPROVALS.equals(renamedFrom.getName()))) {
            if (holdsRecords(created) && !isTrustedCreation(created)) {
                dropUntrustedRecords(created, renamedFrom);
            }
        } else if (renamedFrom != null) {
            moved(renamedFrom, created.getDocumentReference());
        }
    }

    /**
     * Refuses a save of an existing page named {@code Approvals} that no user save event reported, when it changes the
     * page's approval objects or replaces a page holding them, unless it is trusted as a creation is (see
     * {@link #isTrustedCreation}). Such saves check none of the records: a rename made without a move job overwrites
     * its target with edit right alone (the script API's {@code Document#rename}), with no user save event and no
     * deletion event for the page it replaces, and would otherwise take a page out of the workflow, or put forged
     * records in place of a page holding none, which only an admin may do. From XWiki
     * 17.10.13, the minimum version, the rename fires the target's updating event with the replaced page as its
     * original, before deleting it, so cancelling keeps the child. Hand saves are told apart by
     * {@link ApprovalsChangeListener}'s mark, not by the page's creator or creation date, which a rename can match by
     * saving both pages in the same second. A save that leaves the approval objects alone (a rename updating the
     * parent field of the child) goes through.
     */
    private void refuseUncheckedRecords(DocumentUpdatingEvent updating, XWikiDocument saved)
    {
        XWikiDocument original = saved.getOriginalDocument();
        if (!APPROVALS.equals(saved.getDocumentReference().getName()) || original == null || original.isNew()
            || this.checkedSaves.consume(saved)) {
            return;
        }
        if (!changesRecords(original, saved) || isTrustedCreation(saved)) {
            return;
        }
        updating.cancel("Only an admin may change the approval objects of a page named Approvals by this route.");
        this.logger.warn("Refused a save of [{}] changing its approval objects without a hand-save check, by [{}].",
            saved.getDocumentReference(), this.contextProvider.get().getUserReference());
    }

    /**
     * Whether {@code saved} changes the approval objects of {@code original}, or replaces it while it holds some: a
     * page carrying exact copies of a genuine child's records still differs from it by its creator or creation date.
     */
    private static boolean changesRecords(XWikiDocument original, XWikiDocument saved)
    {
        return !sameObjects(original, saved, ApprovalReferences.EVENT_CLASS)
            || !sameObjects(original, saved, ApprovalReferences.SUMMARY_CLASS)
            || isReplacement(saved, original) && holdsRecords(original);
    }

    /**
     * Compares the objects of a class, ignoring the null slots removed objects leave. Equal objects compare equal:
     * {@code DateProperty} stores every date as a plain {@code Date}, so a stored {@code Timestamp} never spoils it.
     */
    private static boolean sameObjects(XWikiDocument original, XWikiDocument saved, LocalDocumentReference xclass)
    {
        return present(original, xclass).equals(present(saved, xclass));
    }

    private static List<BaseObject> present(XWikiDocument page, LocalDocumentReference xclass)
    {
        return page.getXObjects(xclass).stream().filter(Objects::nonNull).collect(Collectors.toList());
    }

    private static boolean isReplacement(XWikiDocument saved, XWikiDocument original)
    {
        return !Objects.equals(saved.getCreatorReference(), original.getCreatorReference())
            || !Objects.equals(time(saved.getCreationDate()), time(original.getCreationDate()));
    }

    /**
     * Compared as milliseconds: a date loaded from the store may be a {@code Timestamp}, which never equals a
     * {@code Date}.
     */
    private static Long time(Date date)
    {
        return date == null ? null : date.getTime();
    }

    /**
     * Whether the approval objects a page named {@code Approvals} was created with may stay. Routes that save without
     * a user save event or a refactoring job event (a script's {@code $xwiki.copyDocument}, a rename made without a
     * move job, an import) reach neither {@link ApprovalsChangeListener} nor {@link #refuseRecordsWithoutTheirPage},
     * so the records they bring are kept only when the extension wrote them (superadmin is the creator: a copy resets
     * the creator to the copier, a rename keeps the renamed page's, and no script can set it), when a copy or move job
     * creates the page (its copies and renames were checked before it saved), or when an admin of the space, as user
     * and as script author, creates it, who may write those rights by hand anyway.
     */
    private boolean isTrustedCreation(XWikiDocument created)
    {
        if (ApprovalReferences.isSuperadmin(created.getCreatorReference())) {
            return true;
        }
        Job job = this.jobContext.getCurrentJob();
        if (job != null && job.getRequest() instanceof AbstractCopyOrMoveRequest) {
            return true;
        }
        XWikiContext xcontext = this.contextProvider.get();
        SpaceReference space = created.getDocumentReference().getLastSpaceReference();
        DocumentReference author = xcontext.getAuthorReference();
        return this.authorizationManager.hasAccess(Right.ADMIN, xcontext.getUserReference(), space)
            && (author == null || this.authorizationManager.hasAccess(Right.ADMIN, author, space));
    }

    /**
     * Refuses a copy or move job's copy or rename of a page holding approval events or a summary onto a page named
     * {@code Approvals}, unless it is the {@code Approvals} child of a page the same job copies or moves.
     * Such a job's saves skip the hand-save checks of {@link ApprovalsChangeListener}, so without
     * this a contributor could copy or rename a page of their own, holding an enter event that matches the parent's
     * history and approvals by anyone, into the records of the parent.
     *
     * @return whether the event was cancelled
     */
    private boolean refuseRecordsWithoutTheirPage(CancelableEvent event, DocumentReference source,
        DocumentReference target, Object data)
    {
        if (!APPROVALS.equals(target.getName())) {
            return false;
        }
        try {
            if (APPROVALS.equals(source.getName()) && data instanceof EntityRequest
                && takesItsPage((EntityRequest) data, source)) {
                return false;
            }
            XWikiDocument page = this.pageStates.page(source);
            if (page == null || !holdsRecords(page)) {
                return false;
            }
            event.cancel(String.format("[%s] holds approval records, which follow only their own page.", source));
        } catch (Exception e) {
            // Failing closed: a page that cannot be read does not become approval records.
            event.cancel(String.format("[%s] cannot be read to check for approval records.", source));
        }
        return true;
    }

    /**
     * @return whether the request copies or moves the page whose records the {@code Approvals} child holds, so that
     *     the child goes along with it: the page itself, a space holding it, or, when the request takes children, a
     *     page above it
     */
    private static boolean takesItsPage(EntityRequest request, DocumentReference child)
    {
        DocumentReference page = PageStates.parentOf(child);
        SpaceReference space = child.getLastSpaceReference();
        for (EntityReference entity : request.getEntityReferences()) {
            if (entity.getType() == EntityType.DOCUMENT) {
                DocumentReference document = new DocumentReference(entity);
                SpaceReference above = document.getLastSpaceReference();
                boolean withChildren = request.isDeep() && ApprovalReferences.child(document) != null;
                if (document.equals(page) || withChildren && isWithin(space, above)) {
                    return true;
                }
            } else if (entity.getType() == EntityType.SPACE && isWithin(space, new SpaceReference(entity))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWithin(SpaceReference space, SpaceReference above)
    {
        return above.equals(space) || space.hasParent(above);
    }

    private static boolean holdsRecords(XWikiDocument page)
    {
        // Removed objects leave null slots behind them, so an empty-looking list is not the test.
        return page.getXObjects(ApprovalReferences.EVENT_CLASS).stream().anyMatch(Objects::nonNull)
            || page.getXObject(ApprovalReferences.SUMMARY_CLASS) != null;
    }

    /**
     * Removes the approval objects of a page named {@code Approvals} created by a route that checks none of them
     * (see {@link #isTrustedCreation}); nothing could refuse the creation itself (a rename made without a move job
     * sends the target's creating event before the deletion this listener matches it with). They would otherwise be
     * the parent's records, written by whoever created the page.
     *
     * @param renamedFrom the page renamed onto it without a move job, or {@code null} for another route
     */
    private void dropUntrustedRecords(XWikiDocument created, DocumentReference renamedFrom)
    {
        String origin = renamedFrom == null ? "created without a check" : "renamed from [" + renamedFrom + "]";
        try {
            XWikiContext xcontext = this.contextProvider.get();
            XWikiDocument page = xcontext.getWiki().getDocument(created.getDocumentReference(), xcontext).clone();
            page.removeXObjects(ApprovalReferences.EVENT_CLASS);
            page.removeXObjects(ApprovalReferences.SUMMARY_CLASS);
            this.writeMarker.run(() -> {
                xcontext.getWiki().saveDocument(page, "Removed the approval objects " + origin,
                    xcontext);
                return null;
            });
            this.logger.warn("Removed the approval objects of [{}], {} by [{}].", created.getDocumentReference(),
                origin, xcontext.getUserReference());
        } catch (Exception e) {
            this.logger.error("Failed to remove the approval objects of [{}], {}.", created.getDocumentReference(),
                origin, e);
        }
    }

    /**
     * A move job moving the {@code Approvals} child of a page under approval onto an existing one (a deleted page's
     * leftover) would replace it before the page's own event can merge into it; the child's move is cancelled, so the
     * job skips it and the page's event merges the records, whichever order the job processes the two pages in.
     */
    private void refuseOverwritingAChild(DocumentRenamingEvent event, DocumentReference sourceChild,
        DocumentReference targetChild)
    {
        try {
            if (this.pageStates.page(targetChild) != null) {
                ApprovalState state = this.pageStates.state(PageStates.parentOf(sourceChild));
                if (state != null && state.isUnderApproval()) {
                    event.cancel(String.format("The approval records [%s] are merged into [%s] by the page's move.",
                        sourceChild, targetChild));
                }
            }
        } catch (Exception e) {
            this.logger.error("Failed to check the move of [{}] to [{}].", sourceChild, targetChild, e);
        }
    }

    private void refuseTerminalTarget(DocumentRenamingEvent event, DocumentReference source, DocumentReference target)
    {
        if (ApprovalReferences.child(source) == null || ApprovalReferences.child(target) != null) {
            return;
        }
        try {
            ApprovalState state = this.pageStates.state(source);
            if (state != null && state.isUnderApproval()) {
                event.cancel(String.format("[%s] is under approval and cannot become the terminal page [%s].", source,
                    target));
            }
        } catch (Exception e) {
            // Failing closed: a page whose state cannot be read is not made terminal.
            event.cancel(String.format("The approval state of [%s] cannot be read.", source));
        }
    }

    private void moved(DocumentReference source, DocumentReference target)
    {
        // A move onto a terminal reference touches no records; nor does the move job's own move of an Approvals child
        // or a WebPreferences, whose targets are terminal and which this listener handles from the page's event. A
        // terminal page moved to a non-terminal reference has no records of its own (load gives none), but a deleted
        // page's leftover restriction at the target is still removed first.
        if (ApprovalReferences.child(target) == null) {
            return;
        }
        try {
            XWikiDocument page = this.pageStates.page(target);
            if (page != null) {
                follow(source, target, this.pageStates.history(page));
            }
        } catch (Exception e) {
            this.logger.error("Failed to move the approval records of [{}] to [{}].", source, target, e);
        }
    }

    private void follow(DocumentReference source, DocumentReference target, List<VersionInfo> history)
        throws Exception
    {
        Records atTarget = this.approvalRecords.load(target);
        Records atSource = this.approvalRecords.load(source);
        boolean ownAtTarget = isOwn(atTarget, history);
        // Only a child the extension wrote names a rule to remove: a hand-made one could name an admin's rule.
        Records.Restriction leftoverRestriction = this.approvalRecords.leftoverRestriction(target, atTarget);
        boolean leftoverRemoved = atTarget.exists() && !ownAtTarget && leftoverRestriction != null;
        Records.Restriction leftoverRemaining = null;
        if (leftoverRemoved) {
            // A deleted page's leftover restriction, removed first, while its summary still names it. A failure here
            // must not stop the page's own records following it: they are what keeps the page under approval.
            try {
                leftoverRemaining = this.readRestriction.remove(target, leftoverRestriction);
            } catch (Exception e) {
                this.logger.error("Failed to remove the read restriction a deleted page left at [{}].", target, e);
                leftoverRemoved = false;
            }
        }
        Records own = ownAtTarget ? atTarget : null;
        if (isOwn(atSource, history)) {
            own = moveRecords(source, target, atSource, atTarget);
        } else if (leftoverRemoved) {
            // No records of the page's own replace the leftover's summary, so it must name what the removal left:
            // keeping the removed rule's number would let oldcore reuse it for an admin's rule, which a later approval
            // or removal could then lift (as at a creation, CreatedPages.removeLeftoverRestriction).
            Records.Restriction remaining = leftoverRemaining;
            this.approvalRecords.update(target,
                current -> current.withSummary(current.getSummary().withRestriction(remaining)), WriteMode.REPORT,
                "Removed the read restriction a deleted page left");
        }
        if (own != null
            && ApprovalStateCalculator.compute(history, own.getEvents()).getLatestApprovedVersion() == null) {
            restrictAfterTheJob(new PendingMove(source, target, own.getSummary().getRestriction()));
        }
    }

    private boolean isOwn(Records records, List<VersionInfo> history)
    {
        return records.exists() && ApprovalStateCalculator.compute(history, records.getEvents()).isUnderApproval();
    }

    private Records moveRecords(DocumentReference source, DocumentReference target, Records atSource,
        Records atTarget) throws Exception
    {
        DocumentReference sourceChild = ApprovalReferences.child(source);
        DocumentReference targetChild = ApprovalReferences.child(target);
        if (!atTarget.exists()) {
            this.approvalRecords.withLock(source, WriteMode.REPORT, () -> {
                this.pageMover.move(sourceChild, targetChild);
                return null;
            });
            return atSource;
        }
        // A leftover child at the target: the page's events are appended after the leftover ones, in their order, so
        // its own enter event is the current one; its summary and rules replace the leftover's.
        List<ApprovalEvent> appended = new ArrayList<>();
        for (ApprovalEvent event : atSource.getEvents()) {
            appended.add(event.toBuilder().number(-1).build());
        }
        Records merged = this.approvalRecords.update(target, current -> {
            List<ApprovalEvent> events = new ArrayList<>(current.getEvents());
            events.addAll(appended);
            return current.withEvents(events).withSummary(atSource.getSummary()).withRules(atSource.getRules())
                .withHidden(true);
        }, WriteMode.REPORT, "Moved the approval records of " + source);
        try {
            this.pageMover.delete(sourceChild);
        } catch (Exception e) {
            // The records are merged at the target, so the page must still get its read restriction there. A child
            // left at the source is a leftover like any other, which the next page created there handles.
            this.logger.error("Failed to delete [{}] after merging its records into [{}].", sourceChild, targetChild,
                e);
        }
        return merged;
    }

    private void restrictAfterTheJob(PendingMove move)
    {
        Job job = this.jobContext.getCurrentJob();
        List<String> jobId = job == null || job.getRequest() == null ? null : job.getRequest().getId();
        if (jobId == null) {
            // Outside a job, or a job no event will name: settled now.
            restrict(move);
        } else {
            this.pending.computeIfAbsent(jobId, id -> new ArrayList<>()).add(move);
        }
    }

    private void settle(List<String> jobId)
    {
        List<PendingMove> moves = jobId == null ? null : this.pending.remove(jobId);
        if (moves != null) {
            moves.forEach(this::restrict);
        }
    }

    /**
     * Settles a moved page's read restriction: written at the target and removed from the source while the page has
     * no approved version, so the summary's number names it where it now is; removed at both when the page was
     * approved while the move job ran, since that approval's own removal ran before the job had moved the
     * {@code WebPreferences}.
     */
    private void restrict(PendingMove move)
    {
        try {
            XWikiDocument page = this.pageStates.page(move.target);
            Records records = this.approvalRecords.load(move.target);
            if (page == null || !records.exists()) {
                return;
            }
            boolean approved = ApprovalStateCalculator.compute(this.pageStates.history(page), records.getEvents())
                .getLatestApprovedVersion() != null;
            Records.Restriction restriction;
            if (approved) {
                // Kept when the object at its number is not the restriction, so that a later approval tries again.
                restriction = this.readRestriction.remove(move.target, move.restriction);
            } else {
                Records.Restriction stored = records.getSummary().getRestriction();
                restriction = this.readRestriction.write(move.target, page.getCreatorReference(), records.getRules(),
                    stored == null ? move.restriction : stored);
            }
            // Stored before the source is cleaned up: a summary still naming the source's number would name no rule at
            // the target, and the first approval would then lift nothing.
            this.approvalRecords.update(move.target,
                current -> current.withSummary(current.getSummary().withRestriction(restriction)),
                WriteMode.REPORT, "Moved the read restriction from " + move.source);
        } catch (Exception e) {
            this.logger.error("Failed to move the read restriction of [{}] to [{}].", move.source, move.target, e);
            return;
        }
        if (move.restriction != null) {
            try {
                this.readRestriction.remove(move.source, move.restriction);
            } catch (Exception e) {
                this.logger.error("Failed to remove the read restriction of [{}] after moving it to [{}].",
                    move.source, move.target, e);
            }
        }
    }

    /**
     * A moved page whose read restriction is settled once its move job finishes, with the restriction number its
     * summary carried when it was moved.
     */
    private static final class PendingMove
    {
        private final DocumentReference source;

        private final DocumentReference target;

        private final Records.Restriction restriction;

        PendingMove(DocumentReference source, DocumentReference target, Records.Restriction restriction)
        {
            this.source = source;
            this.target = target;
            this.restriction = restriction;
        }
    }
}
