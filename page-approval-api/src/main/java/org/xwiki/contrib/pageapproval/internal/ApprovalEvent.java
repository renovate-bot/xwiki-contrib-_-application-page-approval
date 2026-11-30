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
import java.util.Objects;

import org.xwiki.model.reference.DocumentReference;

/**
 * One approval event, as an {@code XWiki.PageApproval.ApprovalEventClass} object stores it. Immutable.
 *
 * @version $Id$
 */
public final class ApprovalEvent
{
    /**
     * The comment of the reject event by which a newer submission withdraws the older candidate, before the newer
     * version. Fixed text, never localized: the approval history reads it back to tell a withdrawal from
     * a rejection ({@link #getSupersedingVersion()}), so changing it turns the withdrawals already stored into
     * rejections there.
     */
    private static final String SUPERSEDED = "superseded by ";

    private final int number;

    private final ApprovalAction action;

    private final String versionNumber;

    private final Date versionDate;

    private final String toVersion;

    private final DocumentReference user;

    private final Date date;

    private final String comment;

    private ApprovalEvent(Builder builder)
    {
        this.number = builder.number;
        this.action = builder.action;
        this.versionNumber = builder.versionNumber;
        this.versionDate = copy(builder.versionDate);
        this.toVersion = builder.toVersion;
        this.user = builder.user;
        this.date = copy(builder.date);
        this.comment = builder.comment;
    }

    /**
     * @param action the action the event records
     * @return a builder for an event of that action
     */
    public static Builder builder(ApprovalAction action)
    {
        return new Builder(action);
    }

    /**
     * @return a builder holding this event's values
     */
    public Builder toBuilder()
    {
        return new Builder(this.action).number(this.number).version(this.versionNumber, this.versionDate)
            .toVersion(this.toVersion).user(this.user).date(this.date).comment(this.comment);
    }

    /**
     * @return the object number, which orders events in the order the service wrote them;
     *     -1 for an event not yet stored
     */
    public int getNumber()
    {
        return this.number;
    }

    /**
     * @return the recorded action, or {@code null} for a value this version does not know
     */
    public ApprovalAction getAction()
    {
        return this.action;
    }

    /**
     * @return the version the action applies to; {@code null} for page-level actions
     */
    public String getVersionNumber()
    {
        return this.versionNumber;
    }

    /**
     * @return the date of that version; {@code null} when there is no version
     */
    public Date getVersionDate()
    {
        return copy(this.versionDate);
    }

    /**
     * @return for an approval, the last version its range covers
     */
    public String getToVersion()
    {
        return this.toVersion;
    }

    /**
     * @return who acted
     */
    public DocumentReference getUser()
    {
        return this.user;
    }

    /**
     * @return when the action happened
     */
    public Date getDate()
    {
        return copy(this.date);
    }

    /**
     * @return the optional comment
     */
    public String getComment()
    {
        return this.comment;
    }

    /**
     * @param version the newer version submitted
     * @return the comment of the reject event that withdraws the older candidate
     */
    public static String supersededComment(String version)
    {
        return SUPERSEDED + version;
    }

    /**
     * @return for a reject event commented as the withdrawal of a candidate by a newer submission, the
     *     version its comment names, which the caller still has to find later in the history; {@code null} otherwise
     */
    public String getSupersedingVersion()
    {
        if (this.action != ApprovalAction.REJECT || this.comment == null || !this.comment.startsWith(SUPERSEDED)) {
            return null;
        }
        String version = this.comment.substring(SUPERSEDED.length()).trim();
        return version.isEmpty() ? null : version;
    }

    /**
     * @param version a version of the page's history
     * @return whether this event names that version, by number and date
     */
    public boolean names(VersionInfo version)
    {
        return version.matches(this.versionNumber, this.versionDate);
    }

    private static Date copy(Date date)
    {
        return date == null ? null : new Date(date.getTime());
    }

    @Override
    public boolean equals(Object other)
    {
        if (!(other instanceof ApprovalEvent)) {
            return false;
        }
        ApprovalEvent event = (ApprovalEvent) other;
        return this.number == event.number && this.action == event.action
            && Objects.equals(this.versionNumber, event.versionNumber)
            && Objects.equals(this.versionDate, event.versionDate) && Objects.equals(this.toVersion, event.toVersion)
            && Objects.equals(this.user, event.user) && Objects.equals(this.date, event.date)
            && Objects.equals(this.comment, event.comment);
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(this.number, this.action, this.versionNumber, this.toVersion);
    }

    @Override
    public String toString()
    {
        return this.number + ":" + (this.action == null ? "?" : this.action.getValue()) + ' ' + this.versionNumber;
    }

    /**
     * Builds an {@link ApprovalEvent}.
     *
     * @version $Id$
     */
    public static final class Builder
    {
        private final ApprovalAction action;

        // An event not yet stored has no object number.
        private int number = -1;

        private String versionNumber;

        private Date versionDate;

        private String toVersion;

        private DocumentReference user;

        private Date date;

        private String comment;

        private Builder(ApprovalAction action)
        {
            this.action = action;
        }

        /**
         * @param objectNumber the event's object number
         * @return this builder
         */
        public Builder number(int objectNumber)
        {
            this.number = objectNumber;
            return this;
        }

        /**
         * @param versionNumberValue the version the action applies to
         * @param versionDateValue the date of that version
         * @return this builder
         */
        public Builder version(String versionNumberValue, Date versionDateValue)
        {
            this.versionNumber = versionNumberValue;
            this.versionDate = copy(versionDateValue);
            return this;
        }

        /**
         * @param toVersionValue the last version an approval covers
         * @return this builder
         */
        public Builder toVersion(String toVersionValue)
        {
            this.toVersion = toVersionValue;
            return this;
        }

        /**
         * @param userValue who acted
         * @return this builder
         */
        public Builder user(DocumentReference userValue)
        {
            this.user = userValue;
            return this;
        }

        /**
         * @param dateValue when the action happened
         * @return this builder
         */
        public Builder date(Date dateValue)
        {
            this.date = copy(dateValue);
            return this;
        }

        /**
         * @param commentValue the optional comment
         * @return this builder
         */
        public Builder comment(String commentValue)
        {
            this.comment = commentValue;
            return this;
        }

        /**
         * @return the event
         */
        public ApprovalEvent build()
        {
            return new ApprovalEvent(this);
        }
    }
}
