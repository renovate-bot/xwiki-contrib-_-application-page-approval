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
package org.xwiki.contrib.pageapproval.script;

import java.util.List;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.xwiki.contrib.pageapproval.ApprovalException;
import org.xwiki.contrib.pageapproval.ApprovalService;
import org.xwiki.contrib.pageapproval.ApprovalStatus;
import org.xwiki.contrib.pageapproval.InitializationReport;
import org.xwiki.contrib.pageapproval.PageArchive;
import org.xwiki.contrib.pageapproval.VersionApproval;
import org.xwiki.contrib.pageapproval.VersionStatus;
import org.xwiki.contrib.pageapproval.internal.ApprovalReferences;
import org.xwiki.contrib.pageapproval.internal.job.InitializationStatus;
import org.xwiki.contrib.pageapproval.internal.job.Initializations;
import org.xwiki.component.annotation.Component;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.script.service.ScriptService;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;

import com.xpn.xwiki.XWikiContext;

/**
 * Script access to the page approval workflow, as {@code $services.pageApproval}. The read methods delegate to
 * {@link ApprovalService}, which returns nothing for a page the current user cannot view. The write methods return
 * {@code false} on failure and keep it for {@link #getLastError()}, and also require the calling script's author to
 * hold the right the service checks for the current user. The UI calls them only from a POST carrying a valid form
 * token.
 *
 * @version $Id$
 * @since 2.0
 */
@Component
@Named("pageApproval")
@Singleton
public class ApprovalScriptService implements ScriptService
{
    /**
     * Where the last write's failure is kept, as XWiki script services keep theirs.
     */
    private static final String ERROR_KEY = "scriptservice.approval.error";

    @Inject
    private ApprovalService approvalService;

    @Inject
    private AuthorizationManager authorizationManager;

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private Execution execution;

    @Inject
    private Initializations initializations;

    /**
     * @param docRef a page
     * @return whether the page is under approval
     * @see ApprovalService#isUnderApproval(DocumentReference)
     */
    public boolean isUnderApproval(DocumentReference docRef)
    {
        return this.approvalService.isUnderApproval(docRef);
    }

    /**
     * @param docRef a page
     * @param version one of its versions
     * @return the status of that version, or {@code null}
     * @see ApprovalService#getVersionStatus(DocumentReference, String)
     */
    public ApprovalStatus getVersionStatus(DocumentReference docRef, String version)
    {
        return this.approvalService.getVersionStatus(docRef, version);
    }

    /**
     * @param docRef a page
     * @return every version with its status and who gave it, oldest first
     * @see ApprovalService#getVersionStatuses(DocumentReference)
     */
    public List<VersionStatus> getVersionStatuses(DocumentReference docRef)
    {
        return this.approvalService.getVersionStatuses(docRef);
    }

    /**
     * @param docRef a page
     * @param version one of its versions
     * @return the approval whose range covers that version, or {@code null}
     * @see ApprovalService#getApproval(DocumentReference, String)
     */
    public VersionApproval getApproval(DocumentReference docRef, String version)
    {
        return this.approvalService.getApproval(docRef, version);
    }

    /**
     * @param docRef a page
     * @return the latest approved version, or {@code null}
     * @see ApprovalService#getLatestApprovedVersion(DocumentReference)
     */
    public String getLatestApprovedVersion(DocumentReference docRef)
    {
        return this.approvalService.getLatestApprovedVersion(docRef);
    }

    /**
     * @param docRef a page
     * @return the version shown when none is requested
     * @see ApprovalService#getDefaultVersion(DocumentReference)
     */
    public String getDefaultVersion(DocumentReference docRef)
    {
        return this.approvalService.getDefaultVersion(docRef);
    }

    /**
     * @param docRef a page
     * @return whether the current user is an approver of the page
     * @see ApprovalService#isApprover(DocumentReference)
     */
    public boolean isApprover(DocumentReference docRef)
    {
        return this.approvalService.isApprover(docRef);
    }

    /**
     * @param docRef a page
     * @return the groups and users the page's approvers rule names
     * @see ApprovalService#getApproversGroups(DocumentReference)
     */
    public List<DocumentReference> getApproversGroups(DocumentReference docRef)
    {
        return this.approvalService.getApproversGroups(docRef);
    }

    /**
     * @param docRef a page
     * @return the page's archiving, or {@code null}
     * @see ApprovalService#getArchive(DocumentReference)
     */
    public PageArchive getArchive(DocumentReference docRef)
    {
        return this.approvalService.getArchive(docRef);
    }

    /**
     * @param docRef a page under approval
     * @param version its current version
     * @param comments an optional comment
     * @return whether the version was submitted; on {@code false}, {@link #getLastError()} says why
     * @see ApprovalService#submitForApproval(DocumentReference, String, String)
     */
    public boolean submitForApproval(DocumentReference docRef, String version, String comments)
    {
        return write(docRef, false, () -> this.approvalService.submitForApproval(docRef, version, comments));
    }

    /**
     * @param docRef a page under approval
     * @param version the version awaiting approval
     * @param comments an optional comment
     * @return whether the version was approved; on {@code false}, {@link #getLastError()} says why
     * @see ApprovalService#approveVersion(DocumentReference, String, String)
     */
    public boolean approveVersion(DocumentReference docRef, String version, String comments)
    {
        return write(docRef, true, () -> this.approvalService.approveVersion(docRef, version, comments));
    }

    /**
     * @param docRef a page under approval
     * @param version the version awaiting approval
     * @param comments an optional comment
     * @return whether the version was rejected; on {@code false}, {@link #getLastError()} says why
     * @see ApprovalService#rejectVersion(DocumentReference, String, String)
     */
    public boolean rejectVersion(DocumentReference docRef, String version, String comments)
    {
        return write(docRef, true, () -> this.approvalService.rejectVersion(docRef, version, comments));
    }

    /**
     * @param docRef a page under approval
     * @param comments an optional comment
     * @return whether the page was archived; on {@code false}, {@link #getLastError()} says why
     * @see ApprovalService#archive(DocumentReference, String)
     */
    public boolean archive(DocumentReference docRef, String comments)
    {
        return write(docRef, true, () -> this.approvalService.archive(docRef, comments));
    }

    /**
     * @param docRef an archived page
     * @param comments an optional comment
     * @return whether the page was restored; on {@code false}, {@link #getLastError()} says why
     * @see ApprovalService#restore(DocumentReference, String)
     */
    public boolean restore(DocumentReference docRef, String comments)
    {
        return write(docRef, true, () -> this.approvalService.restore(docRef, comments));
    }

    /**
     * Starts the initialization job, which enters the wiki's existing pages carrying a workflow class,
     * approved as is. Both the current user and the calling script's author must be wiki admins, so a contributor's
     * script viewed by an admin cannot start it.
     *
     * <p>
     * Returns whether the job started rather than the job itself: a {@code Job} is mutable, and a script holding it
     * could change the wiki and user its request carries and run it again, on another wiki as another user.
     *
     * @return {@code true} when the job started or is already running; {@code false} on failure, and
     *     {@link #getLastError()} says why
     */
    public boolean startInitialization()
    {
        ExecutionContext context = this.execution.getContext();
        if (context != null) {
            context.removeProperty(ERROR_KEY);
        }
        XWikiContext xcontext = this.contextProvider.get();
        WikiReference wiki = xcontext.getWikiReference();
        if (!isWikiAdmin(xcontext.getUserReference(), wiki) || !isWikiAdmin(xcontext.getAuthorReference(), wiki)) {
            keepError(context, new ApprovalException(ApprovalException.Reason.NOT_ALLOWED,
                "Only a wiki admin, from a script a wiki admin wrote, can start the initialization job."));
            return false;
        }
        try {
            return this.initializations.start(wiki) != null;
        } catch (Exception e) {
            keepError(context, new ApprovalException(ApprovalException.Reason.WRITE_FAILED, e.getMessage(), e));
            return false;
        }
    }

    /**
     * @return the report of the current wiki's running or last initialization job, when both the current user and the
     *     calling script's author are wiki admins; {@code null} otherwise or when the job never ran. A copy, never the
     *     job's status, which is mutable for the same reason as the job ({@link #startInitialization()})
     */
    public InitializationReport getInitializationStatus()
    {
        XWikiContext xcontext = this.contextProvider.get();
        WikiReference wiki = xcontext.getWikiReference();
        if (!isWikiAdmin(xcontext.getUserReference(), wiki) || !isWikiAdmin(xcontext.getAuthorReference(), wiki)) {
            return null;
        }
        InitializationStatus status = this.initializations.getStatus(wiki);
        return status == null ? null : new InitializationReport(status.getState().name(), status.getEntered(),
            status.getSkipped(), status.getReported());
    }

    /**
     * @return the failure of the last write method that returned {@code false} in this request, or {@code null}
     */
    public ApprovalException getLastError()
    {
        ExecutionContext context = this.execution.getContext();
        return context == null ? null : (ApprovalException) context.getProperty(ERROR_KEY);
    }

    /**
     * Runs a write once the calling script's author is known to hold the right the service checks on the current
     * user: edit right on the page to submit, edit right on its {@code Approvals} child for the other actions. A script
     * a contributor wrote therefore cannot act as the user who views it.
     */
    private boolean write(DocumentReference docRef, boolean approverAction, Runnable action)
    {
        ExecutionContext context = this.execution.getContext();
        if (context != null) {
            context.removeProperty(ERROR_KEY);
        }
        try {
            DocumentReference page = ApprovalReferences.withoutLocale(docRef);
            DocumentReference target = approverAction && page != null ? ApprovalReferences.child(page) : page;
            if (target == null) {
                throw new ApprovalException(ApprovalException.Reason.NOT_UNDER_APPROVAL,
                    String.format("[%s] has no approval records.", docRef));
            }
            DocumentReference author = this.contextProvider.get().getAuthorReference();
            if (!this.authorizationManager.hasAccess(Right.EDIT, author, target)) {
                throw new ApprovalException(ApprovalException.Reason.NOT_ALLOWED,
                    String.format("The calling script's author [%s] lacks the right this action needs.", author));
            }
            action.run();
            return true;
        } catch (ApprovalException e) {
            keepError(context, e);
            return false;
        } catch (RuntimeException e) {
            keepError(context, new ApprovalException(ApprovalException.Reason.WRITE_FAILED, e.getMessage(), e));
            return false;
        }
    }

    private boolean isWikiAdmin(DocumentReference user, WikiReference wiki)
    {
        return this.authorizationManager.hasAccess(Right.ADMIN, user, wiki);
    }

    private void keepError(ExecutionContext context, ApprovalException error)
    {
        if (context != null) {
            context.setProperty(ERROR_KEY, error);
        }
    }
}
