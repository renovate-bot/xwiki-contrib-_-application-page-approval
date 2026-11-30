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
 * The archiving of a page: who archived it, when, and why.
 *
 * @version $Id$
 * @since 2.0
 */
public final class PageArchive
{
    private final Date date;

    private final DocumentReference user;

    private final String comment;

    /**
     * @param date when the page was archived
     * @param user who archived it
     * @param comment the optional comment
     */
    public PageArchive(Date date, DocumentReference user, String comment)
    {
        this.date = date == null ? null : new Date(date.getTime());
        this.user = user;
        this.comment = comment;
    }

    /**
     * @return when the page was archived
     */
    public Date getDate()
    {
        return this.date == null ? null : new Date(this.date.getTime());
    }

    /**
     * @return who archived it
     */
    public DocumentReference getUser()
    {
        return this.user;
    }

    /**
     * @return the optional comment
     */
    public String getComment()
    {
        return this.comment;
    }
}
