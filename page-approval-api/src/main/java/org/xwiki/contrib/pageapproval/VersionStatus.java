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

import java.util.Date;

import org.xwiki.model.reference.DocumentReference;

/**
 * One version of a page under approval with its status and the action that gave it, as the approval history lists
 * it. That action is the version's latest submit, approve or reject event, or, for a version an approval covers
 * without an event of its own, that approval.
 *
 * @version $Id$
 * @since 2.0
 */
public final class VersionStatus
{
    private final String version;

    private final Date date;

    private final ApprovalStatus status;

    private final DocumentReference user;

    private final Date actionDate;

    private final String approvedVersion;

    private final String supersedingVersion;

    /**
     * @param version the version number
     * @param date the date of the version
     * @param status its status
     * @param user who performed the action that gave the version its status, or {@code null}
     * @param actionDate when, or {@code null}
     * @param approvedVersion for an approved version, the version its approval approved, or {@code null}
     * @param supersedingVersion for a candidate a newer submission withdrew, the newer version, or {@code null}
     */
    public VersionStatus(String version, Date date, ApprovalStatus status, DocumentReference user, Date actionDate,
        String approvedVersion, String supersedingVersion)
    {
        this.version = version;
        this.date = date == null ? null : new Date(date.getTime());
        this.status = status;
        this.user = user;
        this.actionDate = actionDate == null ? null : new Date(actionDate.getTime());
        this.approvedVersion = approvedVersion;
        this.supersedingVersion = supersedingVersion;
    }

    /**
     * @return the version number
     */
    public String getVersion()
    {
        return this.version;
    }

    /**
     * @return the date of the version
     */
    public Date getDate()
    {
        return this.date == null ? null : new Date(this.date.getTime());
    }

    /**
     * @return the status of the version
     */
    public ApprovalStatus getStatus()
    {
        return this.status;
    }

    /**
     * @return who gave the version its status: the submitter of a candidate, the approver of an approved version
     *     (of the approval covering it, for a version approved without an event of its own), the user who rejected a
     *     draft, or, for a draft a newer submission withdrew ({@link #getSupersedingVersion()}), that submission's
     *     author; {@code null} for a draft no action decided, or when the event names no user
     */
    public DocumentReference getUser()
    {
        return this.user;
    }

    /**
     * @return when that action was performed, or {@code null} for a draft no action decided
     */
    public Date getActionDate()
    {
        return this.actionDate == null ? null : new Date(this.actionDate.getTime());
    }

    /**
     * @return for an approved version, the version its approval approved: the version itself, or the earlier one
     *     whose range covers it; {@code null} for a version that is not approved
     */
    public String getApprovedVersion()
    {
        return this.approvedVersion;
    }

    /**
     * @return for a draft that was a candidate until a newer version was submitted, that newer version (the
     *     submission withdraws the older candidate through a reject event, whose user is the newer version's
     *     submitter, not an approver); {@code null} otherwise
     */
    public String getSupersedingVersion()
    {
        return this.supersedingVersion;
    }
}
