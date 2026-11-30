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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.xwiki.contrib.pageapproval.ApprovalStatus;

/**
 * The approval state of a page, derived from its history and its events by {@link ApprovalStateCalculator}, which is
 * the only producer: every reader (service, listeners, job) takes statuses, ranges and the default version from here,
 * so they cannot disagree. Immutable.
 *
 * @version $Id$
 */
public final class ApprovalState
{
    private final boolean underApproval;

    private final ApprovalEvent currentEnter;

    private final String latestApprovedVersion;

    private final String awaitingApproval;

    private final boolean archived;

    private final ApprovalEvent archiveEvent;

    private final Map<String, ApprovalStatus> statuses;

    private final List<Range> approvals;

    private final Map<String, Range> coverage;

    private final Map<String, ApprovalEvent> decisions;

    private final String defaultVersion;

    ApprovalState(Builder builder)
    {
        this.underApproval = builder.currentEnter != null;
        this.currentEnter = builder.currentEnter;
        this.latestApprovedVersion = builder.latestApprovedVersion;
        this.awaitingApproval = builder.awaitingApproval;
        this.archived = builder.archiveEvent != null;
        this.archiveEvent = builder.archiveEvent;
        this.statuses = Collections.unmodifiableMap(new LinkedHashMap<>(builder.statuses));
        this.approvals = List.copyOf(builder.approvals);
        this.coverage = Collections.unmodifiableMap(new LinkedHashMap<>(builder.coverage));
        this.decisions = Collections.unmodifiableMap(new LinkedHashMap<>(builder.decisions));
        this.defaultVersion = builder.defaultVersion;
    }

    /**
     * @return whether the page has a current {@code enter} event
     */
    public boolean isUnderApproval()
    {
        return this.underApproval;
    }

    /**
     * @return the current {@code enter} event, or {@code null} when the page is not under approval
     */
    public ApprovalEvent getCurrentEnter()
    {
        return this.currentEnter;
    }

    /**
     * @return the most recent version, in history order, approved by an event of its own, or {@code null}
     */
    public String getLatestApprovedVersion()
    {
        return this.latestApprovedVersion;
    }

    /**
     * @return the version awaiting approval, or {@code null}
     */
    public String getAwaitingApproval()
    {
        return this.awaitingApproval;
    }

    /**
     * @return whether the latest archive or restore event is an archive
     */
    public boolean isArchived()
    {
        return this.archived;
    }

    /**
     * @return the {@code archive} event in force, or {@code null} when the page is not archived
     */
    public ApprovalEvent getArchiveEvent()
    {
        return this.archiveEvent;
    }

    /**
     * @return the status of every version, in history order; empty when the page is not under approval
     */
    public Map<String, ApprovalStatus> getStatuses()
    {
        return this.statuses;
    }

    /**
     * @param version a version number
     * @return its status, or {@code null} for a version not in the history or a page not under approval
     */
    public ApprovalStatus getStatus(String version)
    {
        return this.statuses.get(version);
    }

    /**
     * @return every approval that counts, in history order of the version it approves, with its range
     */
    public List<Range> getApprovals()
    {
        return this.approvals;
    }

    /**
     * @param version a version number
     * @return the approval whose range covers it, or {@code null}
     */
    public Range getCoveringApproval(String version)
    {
        return this.coverage.get(version);
    }

    /**
     * @param version a version number
     * @return the event that gives it its status: its latest submit, approve or reject event, else the approve event
     *     of the approval covering it; {@code null} for a draft no event decided
     */
    public ApprovalEvent getDecidingEvent(String version)
    {
        return this.decisions.get(version);
    }

    /**
     * @return the approval of the latest approved version, or {@code null}
     */
    public Range getLatestApproval()
    {
        return this.approvals.isEmpty() ? null : this.approvals.get(this.approvals.size() - 1);
    }

    /**
     * @return the version shown when none is requested: the latest covered version, or the current version when
     *     the page has no approved version
     */
    public String getDefaultVersion()
    {
        return this.defaultVersion;
    }

    /**
     * An approval and the range of versions it covers.
     *
     * @version $Id$
     */
    public static final class Range
    {
        private final ApprovalEvent event;

        private final String approvedVersion;

        private final String toVersion;

        Range(ApprovalEvent event, String approvedVersion, String toVersion)
        {
            this.event = event;
            this.approvedVersion = approvedVersion;
            this.toVersion = toVersion;
        }

        /**
         * @return the {@code approve} event
         */
        public ApprovalEvent getEvent()
        {
            return this.event;
        }

        /**
         * @return the approved version
         */
        public String getApprovedVersion()
        {
            return this.approvedVersion;
        }

        /**
         * @return the last version the range covers, as the history holds it
         */
        public String getToVersion()
        {
            return this.toVersion;
        }
    }

    /**
     * Collects a state; used by the calculator only.
     *
     * @version $Id$
     */
    static final class Builder
    {
        private ApprovalEvent currentEnter;

        private String latestApprovedVersion;

        private String awaitingApproval;

        private ApprovalEvent archiveEvent;

        private final Map<String, ApprovalStatus> statuses = new LinkedHashMap<>();

        private final List<Range> approvals = new ArrayList<>();

        private final Map<String, Range> coverage = new LinkedHashMap<>();

        private final Map<String, ApprovalEvent> decisions = new LinkedHashMap<>();

        private String defaultVersion;

        Builder currentEnter(ApprovalEvent value)
        {
            this.currentEnter = value;
            return this;
        }

        Builder latestApprovedVersion(String value)
        {
            this.latestApprovedVersion = value;
            return this;
        }

        Builder awaitingApproval(String value)
        {
            this.awaitingApproval = value;
            return this;
        }

        Builder archiveEvent(ApprovalEvent value)
        {
            this.archiveEvent = value;
            return this;
        }

        Builder status(String version, ApprovalStatus status)
        {
            this.statuses.put(version, status);
            return this;
        }

        Builder approval(Range range)
        {
            this.approvals.add(range);
            return this;
        }

        Builder coverage(String version, Range range)
        {
            this.coverage.put(version, range);
            return this;
        }

        Builder decision(String version, ApprovalEvent event)
        {
            this.decisions.put(version, event);
            return this;
        }

        Builder defaultVersion(String value)
        {
            this.defaultVersion = value;
            return this;
        }

        ApprovalState build()
        {
            return new ApprovalState(this);
        }
    }
}
