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
package org.xwiki.contrib.pageapproval;

import java.util.List;

import org.xwiki.component.annotation.Role;
import org.xwiki.model.reference.DocumentReference;

/**
 * The page approval workflow, exposed to scripts as {@code $services.pageApproval}. Every read method
 * returns nothing ({@code null}, {@code false} or an empty list) for a page the current user cannot view; apart from
 * that, nothing it returns depends on who asks, except {@link #isApprover(DocumentReference)}.
 *
 * @version $Id$
 * @since 2.0
 */
@Role
public interface ApprovalService
{
    /**
     * @param docRef a page
     * @return whether the page is under approval
     */
    boolean isUnderApproval(DocumentReference docRef);

    /**
     * @param docRef a page
     * @param version one of its versions
     * @return the status of that version, or {@code null}
     */
    ApprovalStatus getVersionStatus(DocumentReference docRef, String version);

    /**
     * @param docRef a page
     * @return every version of the page with its status and who gave it, oldest first
     */
    List<VersionStatus> getVersionStatuses(DocumentReference docRef);

    /**
     * @param docRef a page
     * @param version one of its versions
     * @return the approval whose range covers that version, or {@code null} when none does
     */
    VersionApproval getApproval(DocumentReference docRef, String version);

    /**
     * @param docRef a page
     * @return the latest approved version, or {@code null} when the page has none
     */
    String getLatestApprovedVersion(DocumentReference docRef);

    /**
     * @param docRef a page
     * @return the version shown when none is requested: the latest covered version, or the current version when the
     *     page has no approved version
     */
    String getDefaultVersion(DocumentReference docRef);

    /**
     * @param docRef a page
     * @return whether the current user is an approver of the page: edit right on its {@code Approvals} child; {@code
     *     false} for a page not under approval, whose child, if any, is another page's leftover
     */
    boolean isApprover(DocumentReference docRef);

    /**
     * @param docRef a page
     * @return the groups and users the edit rule of the page's {@code Approvals} child names; empty for a page not
     *     under approval
     */
    List<DocumentReference> getApproversGroups(DocumentReference docRef);

    /**
     * @param docRef a page
     * @return the page's archiving, or {@code null} when the page is not archived
     */
    PageArchive getArchive(DocumentReference docRef);

    /**
     * Submits the page's current version, a draft, for approval; a version already awaiting approval is withdrawn
     * with a reject event commented "superseded by" the new one.
     *
     * @param docRef a page under approval
     * @param version its current version
     * @param comments an optional comment
     * @throws ApprovalException when a precondition fails, with nothing recorded, or the records cannot be written
     */
    void submitForApproval(DocumentReference docRef, String version, String comments) throws ApprovalException;

    /**
     * Approves the version awaiting approval, covering the whitelisted versions saved on top of it, and
     * lifts the read restriction.
     *
     * @param docRef a page under approval
     * @param version the version awaiting approval
     * @param comments an optional comment
     * @throws ApprovalException when a precondition fails, with nothing recorded, or a write fails
     */
    void approveVersion(DocumentReference docRef, String version, String comments) throws ApprovalException;

    /**
     * Rejects the version awaiting approval, which returns to draft.
     *
     * @param docRef a page under approval
     * @param version the version awaiting approval
     * @param comments an optional comment
     * @throws ApprovalException when a precondition fails, with nothing recorded, or the records cannot be written
     */
    void rejectVersion(DocumentReference docRef, String version, String comments) throws ApprovalException;

    /**
     * Archives the page: records the event and marks the page hidden, saved as the archiver.
     *
     * @param docRef a page under approval that is not archived
     * @param comments an optional comment
     * @throws ApprovalException when a precondition fails, with nothing recorded, or a write fails
     */
    void archive(DocumentReference docRef, String comments) throws ApprovalException;

    /**
     * Restores an archived page: records the event and clears its hidden flag.
     *
     * @param docRef an archived page
     * @param comments an optional comment
     * @throws ApprovalException when a precondition fails, with nothing recorded, or a write fails
     */
    void restore(DocumentReference docRef, String comments) throws ApprovalException;
}
