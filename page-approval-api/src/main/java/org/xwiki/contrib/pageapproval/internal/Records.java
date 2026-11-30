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
import java.util.List;
import java.util.Objects;

/**
 * What a page's {@code Approvals} child holds: its events, its approval summary, its page-level rights
 * rules and its hidden flag. Immutable; the {@code with} methods return a changed copy.
 *
 * @version $Id$
 */
public final class Records
{
    private static final Records NONE = new Records(false, List.of(), Summary.EMPTY, List.of(), false);

    private final boolean exists;

    private final List<ApprovalEvent> events;

    private final Summary summary;

    private final List<Rule> rules;

    private final boolean hidden;

    Records(boolean exists, List<ApprovalEvent> events, Summary summary, List<Rule> rules, boolean hidden)
    {
        this.exists = exists;
        this.events = List.copyOf(events);
        this.summary = summary;
        this.rules = List.copyOf(rules);
        this.hidden = hidden;
    }

    /**
     * @return the records of a page with no {@code Approvals} child
     */
    public static Records none()
    {
        return NONE;
    }

    /**
     * @return the records of a child that exists and holds nothing yet
     */
    public static Records existing()
    {
        return new Records(true, List.of(), Summary.EMPTY, List.of(), false);
    }

    /**
     * @return whether the child exists
     */
    public boolean exists()
    {
        return this.exists;
    }

    /**
     * @return the events, in object number order
     */
    public List<ApprovalEvent> getEvents()
    {
        return this.events;
    }

    /**
     * @return the approval summary; empty when the child has none
     */
    public Summary getSummary()
    {
        return this.summary;
    }

    /**
     * @return the child's page-level rights rules
     */
    public List<Rule> getRules()
    {
        return this.rules;
    }

    /**
     * @return whether the child is hidden
     */
    public boolean isHidden()
    {
        return this.hidden;
    }

    /**
     * @param event an event to append; it gets its object number when stored
     * @return a copy with the event appended
     */
    public Records withEvent(ApprovalEvent event)
    {
        List<ApprovalEvent> appended = new ArrayList<>(this.events);
        appended.add(event);
        return new Records(this.exists, appended, this.summary, this.rules, this.hidden);
    }

    /**
     * @param newEvents the events
     * @return a copy with these events
     */
    public Records withEvents(List<ApprovalEvent> newEvents)
    {
        return new Records(this.exists, newEvents, this.summary, this.rules, this.hidden);
    }

    /**
     * @param newSummary the summary
     * @return a copy with this summary
     */
    public Records withSummary(Summary newSummary)
    {
        return new Records(this.exists, this.events, newSummary, this.rules, this.hidden);
    }

    /**
     * @param newRules the child's page-level rules
     * @return a copy with these rules
     */
    public Records withRules(List<Rule> newRules)
    {
        return new Records(this.exists, this.events, this.summary, newRules, this.hidden);
    }

    /**
     * @param newHidden the child's hidden flag
     * @return a copy with this flag
     */
    public Records withHidden(boolean newHidden)
    {
        return new Records(this.exists, this.events, this.summary, this.rules, newHidden);
    }

    /**
     * The approval summary: fields derived from the events, which the store recomputes on every write,
     * and the carried read restriction.
     *
     * @version $Id$
     */
    public static final class Summary
    {
        /**
         * The summary of a child that has none.
         */
        public static final Summary EMPTY = new Summary(false, null, false, null);

        private final boolean approved;

        private final String candidateVersion;

        private final boolean archived;

        private final Restriction restriction;

        /**
         * @param approved whether the page has an approved version
         * @param candidateVersion the version awaiting approval, or {@code null}
         * @param archived whether the page is archived
         * @param restriction the read restriction the summary names, or {@code null}
         */
        public Summary(boolean approved, String candidateVersion, boolean archived, Restriction restriction)
        {
            this.approved = approved;
            this.candidateVersion = candidateVersion;
            this.archived = archived;
            this.restriction = restriction;
        }

        /**
         * @param state the state derived from the events
         * @return a summary with the derived fields taken from the state and the restriction kept
         */
        public Summary derivedFrom(ApprovalState state)
        {
            return new Summary(state.getLatestApprovedVersion() != null, state.getAwaitingApproval(),
                state.isArchived(), this.restriction);
        }

        /**
         * @param newRestriction the read restriction, or {@code null}
         * @return a copy naming that restriction
         */
        public Summary withRestriction(Restriction newRestriction)
        {
            return new Summary(this.approved, this.candidateVersion, this.archived, newRestriction);
        }

        /**
         * @return whether the page has an approved version
         */
        public boolean isApproved()
        {
            return this.approved;
        }

        /**
         * @return the version awaiting approval, or {@code null}
         */
        public String getCandidateVersion()
        {
            return this.candidateVersion;
        }

        /**
         * @return whether the page is archived
         */
        public boolean isArchived()
        {
            return this.archived;
        }

        /**
         * @return the read restriction the summary names, or {@code null}
         */
        public Restriction getRestriction()
        {
            return this.restriction;
        }

        @Override
        public boolean equals(Object other)
        {
            if (!(other instanceof Summary)) {
                return false;
            }
            Summary summary = (Summary) other;
            return this.approved == summary.approved && this.archived == summary.archived
                && Objects.equals(this.candidateVersion, summary.candidateVersion)
                && Objects.equals(this.restriction, summary.restriction);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(this.approved, this.candidateVersion, this.archived, this.restriction);
        }
    }

    /**
     * The read restriction a summary names: the number of its object in the page's
     * {@code WebPreferences} and the subjects the extension wrote there, by which that object is recognized.
     *
     * @version $Id$
     */
    public static final class Restriction
    {
        private final int number;

        private final List<String> groups;

        private final List<String> users;

        /**
         * @param number the object's number
         * @param groups the groups written in the object, as written
         * @param users the users written in the object, as written
         */
        public Restriction(int number, List<String> groups, List<String> users)
        {
            this.number = number;
            this.groups = List.copyOf(groups);
            this.users = List.copyOf(users);
        }

        /**
         * @return the object's number
         */
        public int getNumber()
        {
            return this.number;
        }

        /**
         * @return the groups written in the object
         */
        public List<String> getGroups()
        {
            return this.groups;
        }

        /**
         * @return the users written in the object
         */
        public List<String> getUsers()
        {
            return this.users;
        }

        @Override
        public boolean equals(Object other)
        {
            if (!(other instanceof Restriction)) {
                return false;
            }
            Restriction restriction = (Restriction) other;
            return this.number == restriction.number && this.groups.equals(restriction.groups)
                && this.users.equals(restriction.users);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(this.number, this.groups, this.users);
        }

        @Override
        public String toString()
        {
            return String.format("%d (groups %s, users %s)", this.number, this.groups, this.users);
        }
    }

    /**
     * One page-level rights rule ({@code XWiki.XWikiRights} object) of the child.
     *
     * @version $Id$
     */
    public static final class Rule
    {
        private final List<String> levels;

        private final List<String> groups;

        private final List<String> users;

        private final boolean allow;

        /**
         * @param levels the rights the rule applies to, such as {@code edit}
         * @param groups the groups it names, as stored
         * @param users the users it names, as stored
         * @param allow whether it allows (else denies)
         */
        public Rule(List<String> levels, List<String> groups, List<String> users, boolean allow)
        {
            this.levels = List.copyOf(levels);
            this.groups = List.copyOf(groups);
            this.users = List.copyOf(users);
            this.allow = allow;
        }

        /**
         * @return the rights the rule applies to
         */
        public List<String> getLevels()
        {
            return this.levels;
        }

        /**
         * @return the groups it names
         */
        public List<String> getGroups()
        {
            return this.groups;
        }

        /**
         * @return the users it names
         */
        public List<String> getUsers()
        {
            return this.users;
        }

        /**
         * @return whether it allows
         */
        public boolean isAllow()
        {
            return this.allow;
        }

        /**
         * @return whether it is an allow rule for edit naming at least one group or user, as XWiki reads such rules
         */
        public boolean isEditAllowNamingSomeone()
        {
            return this.allow && this.levels.contains("edit") && !(this.groups.isEmpty() && this.users.isEmpty());
        }

        @Override
        public boolean equals(Object other)
        {
            if (!(other instanceof Rule)) {
                return false;
            }
            Rule rule = (Rule) other;
            return this.allow == rule.allow && this.levels.equals(rule.levels) && this.groups.equals(rule.groups)
                && this.users.equals(rule.users);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(this.levels, this.groups, this.users, this.allow);
        }
    }
}
