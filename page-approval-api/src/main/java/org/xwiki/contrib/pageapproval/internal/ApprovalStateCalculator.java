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
import java.util.Comparator;
import java.util.List;

import org.xwiki.contrib.pageapproval.ApprovalStatus;

/**
 * Derives a page's approval state from its history and its events: each version's status, the range each approval
 * covers, and the version shown by default. A pure function, with no XWiki dependency, so the fixtures of
 * {@code state.yaml} test it directly.
 *
 * @version $Id$
 */
public final class ApprovalStateCalculator
{
    private ApprovalStateCalculator()
    {
    }

    /**
     * @param history the page's versions, oldest first; version order is this order, never string order ("1.10"
     *     follows "1.9")
     * @param events the page's events, in any order; they are ordered by object number, the order the service wrote
     *     them
     * @return the derived state
     */
    public static ApprovalState compute(List<VersionInfo> history, List<ApprovalEvent> events)
    {
        List<ApprovalEvent> ordered = new ArrayList<>(events);
        ordered.sort(Comparator.comparingInt(ApprovalEvent::getNumber));

        ApprovalState.Builder state = new ApprovalState.Builder();
        ApprovalEvent enter = findCurrentEnter(history, ordered);
        if (enter == null) {
            return state.defaultVersion(currentVersion(history)).build();
        }
        state.currentEnter(enter);
        List<ApprovalEvent> counted = countedEvents(ordered, enter);
        state.archiveEvent(archiveEvent(counted));

        StatusWalk walk = new StatusWalk(history, state);
        ApprovalEvent[] own = ownStatusEvents(history, counted);
        for (int index = 0; index < history.size(); index++) {
            walk.visit(index, own[index]);
        }
        walk.finish();
        return state.build();
    }

    /**
     * Only events written after the current enter event count: the others were left by another page that lived at
     * the same reference.
     */
    private static List<ApprovalEvent> countedEvents(List<ApprovalEvent> ordered, ApprovalEvent enter)
    {
        List<ApprovalEvent> counted = new ArrayList<>();
        for (ApprovalEvent event : ordered) {
            if (event.getNumber() > enter.getNumber()) {
                counted.add(event);
            }
        }
        return counted;
    }

    /**
     * The page is archived when the latest archive or restore event is an archive; that event is returned.
     */
    private static ApprovalEvent archiveEvent(List<ApprovalEvent> counted)
    {
        ApprovalEvent archive = null;
        for (ApprovalEvent event : counted) {
            if (event.getAction() == ApprovalAction.ARCHIVE || event.getAction() == ApprovalAction.RESTORE) {
                archive = event.getAction() == ApprovalAction.ARCHIVE ? event : null;
            }
        }
        return archive;
    }

    /**
     * The latest status event of each version, which decides its status.
     */
    private static ApprovalEvent[] ownStatusEvents(List<VersionInfo> history, List<ApprovalEvent> counted)
    {
        ApprovalEvent[] own = new ApprovalEvent[history.size()];
        for (ApprovalEvent event : counted) {
            int index = indexOf(history, event);
            if (index >= 0 && event.getAction() != null && event.getAction().isStatusAction()) {
                own[index] = event;
            }
        }
        return own;
    }

    private static String currentVersion(List<VersionInfo> history)
    {
        return history.isEmpty() ? null : history.get(history.size() - 1).getNumber();
    }

    private static ApprovalStatus statusOf(ApprovalAction action)
    {
        switch (action) {
            case SUBMIT:
                return ApprovalStatus.CANDIDATE;
            case APPROVE:
                return ApprovalStatus.APPROVED;
            default:
                return ApprovalStatus.DRAFT;
        }
    }

    /**
     * The index of the last version a range covers. A {@code toVersion} that is missing, not in the history, or before
     * the approved version covers nothing beyond the approved version: a range only grows by confirmation
     * (failing closed).
     */
    private static int rangeEnd(List<VersionInfo> history, int approvedIndex, String toVersion)
    {
        for (int index = history.size() - 1; index > approvedIndex; index--) {
            if (history.get(index).getNumber().equals(toVersion)) {
                return index;
            }
        }
        return approvedIndex;
    }

    private static ApprovalEvent findCurrentEnter(List<VersionInfo> history, List<ApprovalEvent> ordered)
    {
        ApprovalEvent current = null;
        for (ApprovalEvent event : ordered) {
            if (event.getAction() == ApprovalAction.ENTER && indexOf(history, event) >= 0) {
                // The latest matching enter event is the current one.
                current = event;
            }
        }
        return current;
    }

    private static int indexOf(List<VersionInfo> history, ApprovalEvent event)
    {
        for (int index = 0; index < history.size(); index++) {
            if (event.names(history.get(index))) {
                return index;
            }
        }
        return -1;
    }

    /**
     * Walks the history oldest first, tracking the most recent approval and its range: a version is covered when it
     * lies in the range of the most recent approved version at or before it.
     *
     * @version $Id$
     */
    private static final class StatusWalk
    {
        private final List<VersionInfo> history;

        private final ApprovalState.Builder state;

        private ApprovalState.Range latest;

        private int latestEnd = -1;

        private String awaiting;

        StatusWalk(List<VersionInfo> history, ApprovalState.Builder state)
        {
            this.history = history;
            this.state = state;
        }

        void visit(int index, ApprovalEvent own)
        {
            String version = this.history.get(index).getNumber();
            ApprovalAction action = own == null ? null : own.getAction();
            if (action == ApprovalAction.APPROVE) {
                // A newer approval supersedes the older ones: only its range covers the versions after it.
                this.latestEnd = rangeEnd(this.history, index, own.getToVersion());
                this.latest = new ApprovalState.Range(own, version, this.history.get(this.latestEnd).getNumber());
                this.state.approval(this.latest);
            }
            boolean covered = this.latest != null && index <= this.latestEnd;
            if (action == null) {
                this.state.status(version, covered ? ApprovalStatus.APPROVED : ApprovalStatus.DRAFT);
            } else {
                this.state.status(version, statusOf(action));
            }
            if (covered && (action == null || action == ApprovalAction.APPROVE)) {
                this.state.coverage(version, this.latest);
            }
            recordDecision(version, own, covered);
            if (action == ApprovalAction.SUBMIT) {
                this.awaiting = version;
            }
        }

        /**
         * Records the event that decided the version's status: its own status event wins over a range covering it,
         * as in the status computation of {@link #visit}.
         */
        private void recordDecision(String version, ApprovalEvent own, boolean covered)
        {
            if (own != null) {
                this.state.decision(version, own);
            } else if (covered) {
                this.state.decision(version, this.latest.getEvent());
            }
        }

        void finish()
        {
            this.state.awaitingApproval(this.awaiting);
            if (this.latest != null) {
                this.state.latestApprovedVersion(this.latest.getApprovedVersion());
                this.state.defaultVersion(this.latest.getToVersion());
            } else {
                this.state.defaultVersion(currentVersion(this.history));
            }
        }
    }
}
