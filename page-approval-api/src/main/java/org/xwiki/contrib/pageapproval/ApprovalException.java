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

/**
 * Why an approval action failed. Unchecked, since the service methods declare no exception; the script
 * service turns it into a {@code false} return and keeps it for {@code getLastError()}.
 *
 * @version $Id$
 * @since 2.0
 */
public class ApprovalException extends RuntimeException
{
    /**
     * Why an action was refused or failed. The precondition reasons correspond one to one to the {@code reason} values
     * of the {@code actions.yaml} fixtures.
     *
     * @version $Id$
     */
    public enum Reason
    {
        /**
         * The page is not under approval.
         */
        NOT_UNDER_APPROVAL,

        /**
         * The caller lacks the right the action needs.
         */
        NOT_ALLOWED,

        /**
         * Submit names a version that is not the page's current one.
         */
        NOT_CURRENT_VERSION,

        /**
         * Submit names a version that is not a draft.
         */
        NOT_A_DRAFT,

        /**
         * Approve or reject names a version that is not awaiting approval.
         */
        NOT_AWAITING_APPROVAL,

        /**
         * The page is archived.
         */
        ARCHIVED,

        /**
         * Restore names a page that is not archived.
         */
        NOT_ARCHIVED,

        /**
         * The records could not be written.
         */
        WRITE_FAILED
    }

    private static final long serialVersionUID = 1L;

    private final Reason reason;

    /**
     * @param reason why the action failed
     * @param message the detail
     */
    public ApprovalException(Reason reason, String message)
    {
        super(message);
        this.reason = reason;
    }

    /**
     * @param reason why the action failed
     * @param message the detail
     * @param cause the underlying failure
     */
    public ApprovalException(Reason reason, String message, Throwable cause)
    {
        super(message, cause);
        this.reason = reason;
    }

    /**
     * @return why the action failed
     */
    public Reason getReason()
    {
        return this.reason;
    }
}
