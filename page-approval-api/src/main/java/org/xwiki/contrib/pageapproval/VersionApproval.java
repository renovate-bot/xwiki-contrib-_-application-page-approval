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
 * An approval and the range of versions it covers.
 *
 * @version $Id$
 * @since 2.0
 */
public final class VersionApproval
{
    private final String approvedVersion;

    private final String toVersion;

    private final DocumentReference approver;

    private final Date date;

    private final String comment;

    /**
     * @param approvedVersion the approved version
     * @param toVersion the last version the approval covers
     * @param approver who approved
     * @param date when
     * @param comment the optional comment
     */
    public VersionApproval(String approvedVersion, String toVersion, DocumentReference approver, Date date,
        String comment)
    {
        this.approvedVersion = approvedVersion;
        this.toVersion = toVersion;
        this.approver = approver;
        this.date = date == null ? null : new Date(date.getTime());
        this.comment = comment;
    }

    /**
     * @return the approved version
     */
    public String getApprovedVersion()
    {
        return this.approvedVersion;
    }

    /**
     * @return the last version the approval covers
     */
    public String getToVersion()
    {
        return this.toVersion;
    }

    /**
     * @return who approved
     */
    public DocumentReference getApprover()
    {
        return this.approver;
    }

    /**
     * @return when the version was approved
     */
    public Date getDate()
    {
        return this.date == null ? null : new Date(this.date.getTime());
    }

    /**
     * @return the optional comment
     */
    public String getComment()
    {
        return this.comment;
    }
}
