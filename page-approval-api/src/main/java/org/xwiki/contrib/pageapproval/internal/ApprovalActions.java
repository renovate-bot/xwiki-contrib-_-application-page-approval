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

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.xwiki.contrib.pageapproval.ApprovalException;
import org.xwiki.contrib.pageapproval.ApprovalException.Reason;
import org.xwiki.contrib.pageapproval.ApprovalStatus;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.ContextualAuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.user.CurrentUserReference;
import org.xwiki.user.UserReferenceResolver;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * The write actions of the approval service. Each checks its preconditions on
 * the records as reloaded under the {@code Approvals} child's lock, so a failing action records nothing, and records
 * its event as the current user. The service writes the records with its own rights after checking the caller: the
 * submitter needs edit right on the page, every other action edit right on the child, that is, being an approver.
 *
 * @version $Id$
 */
@Component(roles = ApprovalActions.class)
@Singleton
public class ApprovalActions
{
    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private ContextualAuthorizationManager authorization;

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private VersionHistory versionHistory;

    @Inject
    private ApprovalRangeExtension rangeExtension;

    @Inject
    private ReadRestriction readRestriction;

    @Inject
    private ApprovalWriteMarker writeMarker;

    @Inject
    private UserReferenceResolver<CurrentUserReference> currentUserResolver;

    /**
     * @param docRef a page
     * @param version its current version
     * @param comment an optional comment
     * @see org.xwiki.contrib.pageapproval.ApprovalService#submitForApproval(DocumentReference, String, String)
     */
    public void submit(DocumentReference docRef, String version, String comment)
    {
        DocumentReference page = ApprovalReferences.withoutLocale(docRef);
        this.approvalRecords.update(page, current -> {
            Target target = target(page);
            ApprovalState state = target.state(current);
            if (!this.authorization.hasAccess(Right.EDIT, target.page)) {
                throw refused(Reason.NOT_ALLOWED, "edit right on the page is needed to submit it");
            }
            requireNotArchived(state);
            // Null-safe: a script naming no version fails this precondition, not as a write failure.
            if (!target.currentVersion().equals(version)) {
                throw refused(Reason.NOT_CURRENT_VERSION, "only the current version can be submitted");
            }
            if (state.getStatus(version) != ApprovalStatus.DRAFT) {
                throw refused(Reason.NOT_A_DRAFT, "only a draft can be submitted");
            }
            Records next = current;
            String older = state.getAwaitingApproval();
            if (older != null) {
                // A newer submission withdraws the older candidate.
                next = next.withEvent(
                    target.event(ApprovalAction.REJECT, older, ApprovalEvent.supersededComment(version)));
            }
            return next.withEvent(target.event(ApprovalAction.SUBMIT, version, comment));
        }, WriteMode.REPORT, "Submitted version " + version + " for approval");
    }

    /**
     * @param docRef a page
     * @param version the version awaiting approval
     * @param comment an optional comment
     * @see org.xwiki.contrib.pageapproval.ApprovalService#approveVersion(DocumentReference, String, String)
     */
    public void approve(DocumentReference docRef, String version, String comment)
    {
        DocumentReference page = ApprovalReferences.withoutLocale(docRef);
        Records approved = this.approvalRecords.update(page, current -> {
            // Read under the lock: a whitelisted save completing after this read finds the approve event when its
            // coverage listener takes the lock, and one completing before it is in the history the extension walks.
            Target target = target(page);
            ApprovalState state = target.state(current);
            requireApprover(target.page);
            requireNotArchived(state);
            requireAwaiting(state, version);
            String toVersion = this.rangeExtension.extend(target.document, target.history, version);
            return current.withEvent(
                target.event(ApprovalAction.APPROVE, version, comment).toBuilder().toVersion(toVersion).build());
        }, WriteMode.REPORT, "Approved version " + version);
        // The approve event is recorded first and the restriction lifted after it: a failure in between leaves the
        // page restricted, still named by its summary, rather than open with nothing approved.
        Records.Restriction restriction = approved.getSummary().getRestriction();
        if (restriction != null) {
            Records.Restriction kept;
            try {
                kept = this.readRestriction.remove(page, restriction);
            } catch (Exception e) {
                throw new ApprovalException(Reason.WRITE_FAILED,
                    String.format("Version [%s] of [%s] is approved, but its read restriction could not be lifted.",
                        version, page), e);
            }
            // When the object at its number is not the restriction, the summary keeps naming it, so that a later
            // approval tries again.
            if (kept == null) {
                this.approvalRecords.update(page,
                    current -> current.withSummary(current.getSummary().withRestriction(null)), WriteMode.REPORT,
                    "Lifted the read restriction");
            }
        }
    }

    /**
     * @param docRef a page
     * @param version the version awaiting approval
     * @param comment an optional comment
     * @see org.xwiki.contrib.pageapproval.ApprovalService#rejectVersion(DocumentReference, String, String)
     */
    public void reject(DocumentReference docRef, String version, String comment)
    {
        DocumentReference page = ApprovalReferences.withoutLocale(docRef);
        this.approvalRecords.update(page, current -> {
            Target target = target(page);
            ApprovalState state = target.state(current);
            requireApprover(target.page);
            // No archived precondition: a candidate pending on an archived page can still be rejected.
            requireAwaiting(state, version);
            return current.withEvent(target.event(ApprovalAction.REJECT, version, comment));
        }, WriteMode.REPORT, "Rejected version " + version);
    }

    /**
     * @param docRef a page
     * @param comment an optional comment
     * @see org.xwiki.contrib.pageapproval.ApprovalService#archive(DocumentReference, String)
     */
    public void archive(DocumentReference docRef, String comment)
    {
        DocumentReference page = ApprovalReferences.withoutLocale(docRef);
        this.approvalRecords.update(page, current -> {
            Target target = target(page);
            ApprovalState state = target.state(current);
            requireApprover(target.page);
            requireNotArchived(state);
            return current.withEvent(target.event(ApprovalAction.ARCHIVE, null, comment));
        }, WriteMode.REPORT, "Archived the page");
        setHidden(page, true, "Archived");
    }

    /**
     * @param docRef a page
     * @param comment an optional comment
     * @see org.xwiki.contrib.pageapproval.ApprovalService#restore(DocumentReference, String)
     */
    public void restore(DocumentReference docRef, String comment)
    {
        DocumentReference page = ApprovalReferences.withoutLocale(docRef);
        this.approvalRecords.update(page, current -> {
            Target target = target(page);
            ApprovalState state = target.state(current);
            requireApprover(target.page);
            if (!state.isArchived()) {
                throw refused(Reason.NOT_ARCHIVED, "only an archived page can be restored");
            }
            return current.withEvent(target.event(ApprovalAction.RESTORE, null, comment));
        }, WriteMode.REPORT, "Restored the page");
        setHidden(page, false, "Restored");
    }

    /**
     * Saves the page's hidden flag, after the event, outside the records lock, so the coverage listener takes that
     * lock on its own when this whitelisted save reaches it. The archiver becomes the original metadata
     * author only, which the history shows as the last author; the effective metadata author, whose
     * rights the page's object code runs with, is kept, as XWiki's comment action keeps it: setting it would hand that
     * code the archiver's rights.
     */
    private void setHidden(DocumentReference page, boolean hidden, String comment)
    {
        XWikiContext xcontext = this.contextProvider.get();
        try {
            XWikiDocument document = xcontext.getWiki().getDocument(page, xcontext).clone();
            document.setHidden(hidden);
            document.getAuthors()
                .setOriginalMetadataAuthor(this.currentUserResolver.resolve(CurrentUserReference.INSTANCE));
            // Neither the flag nor an unchanged author marks the page changed: without this, a restore by the user who
            // archived would be saved with no new version, and the history would keep the page hidden.
            document.setMetaDataDirty(true);
            this.writeMarker.run(() -> {
                xcontext.getWiki().saveDocument(document, comment, xcontext);
                return null;
            });
        } catch (Exception e) {
            throw new ApprovalException(Reason.WRITE_FAILED,
                String.format("The event is recorded, but the hidden flag of [%s] could not be saved.", page), e);
        }
    }

    private void requireApprover(DocumentReference page)
    {
        if (!this.authorization.hasAccess(Right.EDIT, ApprovalReferences.child(page))) {
            throw refused(Reason.NOT_ALLOWED, "only approvers can do this");
        }
    }

    private static void requireNotArchived(ApprovalState state)
    {
        if (state.isArchived()) {
            throw refused(Reason.ARCHIVED, "the page is archived");
        }
    }

    private static void requireAwaiting(ApprovalState state, String version)
    {
        if (version == null || !version.equals(state.getAwaitingApproval())) {
            throw refused(Reason.NOT_AWAITING_APPROVAL, "only the version awaiting approval can be decided");
        }
    }

    private static ApprovalException refused(Reason reason, String message)
    {
        return new ApprovalException(reason, message);
    }

    private Target target(DocumentReference page)
    {
        XWikiContext xcontext = this.contextProvider.get();
        try {
            XWikiDocument document = xcontext.getWiki().getDocument(page, xcontext);
            if (document.isNew()) {
                throw refused(Reason.NOT_UNDER_APPROVAL, String.format("[%s] does not exist", page));
            }
            return new Target(page, document, this.versionHistory.get(document), xcontext.getUserReference());
        } catch (ApprovalException e) {
            throw e;
        } catch (Exception e) {
            throw new ApprovalException(Reason.WRITE_FAILED, String.format("Failed to read [%s].", page), e);
        }
    }

    /**
     * The page an action applies to, its history, and who acts.
     */
    private static final class Target
    {
        private final DocumentReference page;

        private final XWikiDocument document;

        private final List<VersionInfo> history;

        private final DocumentReference user;

        private final Date now = new Date();

        Target(DocumentReference page, XWikiDocument document, List<VersionInfo> history, DocumentReference user)
        {
            this.page = page;
            this.document = document;
            this.history = history;
            this.user = user;
        }

        ApprovalState state(Records records)
        {
            ApprovalState state = ApprovalStateCalculator.compute(this.history, records.getEvents());
            if (!state.isUnderApproval()) {
                throw refused(Reason.NOT_UNDER_APPROVAL, String.format("[%s] is not under approval", this.page));
            }
            return state;
        }

        String currentVersion()
        {
            return this.history.isEmpty() ? null : this.history.get(this.history.size() - 1).getNumber();
        }

        ApprovalEvent event(ApprovalAction action, String version, String comment)
        {
            Date versionDate = null;
            for (VersionInfo info : this.history) {
                if (info.getNumber().equals(version)) {
                    versionDate = info.getDate();
                }
            }
            return ApprovalEvent.builder(action).version(version, versionDate).user(this.user).date(this.now)
                .comment(comment).build();
        }
    }
}
