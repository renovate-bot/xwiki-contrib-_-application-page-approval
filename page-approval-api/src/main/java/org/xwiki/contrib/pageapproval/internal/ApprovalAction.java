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

import java.util.Locale;

/**
 * The action an approval event records, as the {@code action} property of {@code XWiki.PageApproval.ApprovalEventClass}
 * stores it.
 *
 * @version $Id$
 */
public enum ApprovalAction
{
    /**
     * The page entered the workflow.
     */
    ENTER,

    /**
     * A version was submitted for approval.
     */
    SUBMIT,

    /**
     * A version was approved.
     */
    APPROVE,

    /**
     * A version was rejected, or withdrawn by a newer submission.
     */
    REJECT,

    /**
     * The page was archived.
     */
    ARCHIVE,

    /**
     * The page was restored from the archive.
     */
    RESTORE;

    /**
     * @return the value stored in the event object
     */
    public String getValue()
    {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param value a stored action value
     * @return the action, or {@code null} for a value this version does not know (such an event changes no state)
     */
    public static ApprovalAction fromValue(String value)
    {
        for (ApprovalAction action : values()) {
            if (action.getValue().equals(value)) {
                return action;
            }
        }
        return null;
    }

    /**
     * @return whether this action sets the status of the version it names
     */
    public boolean isStatusAction()
    {
        return this == SUBMIT || this == APPROVE || this == REJECT;
    }
}
