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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.xwiki.contrib.pageapproval.ApprovalStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the {@code deriveState} fixtures of {@code state.yaml} against {@link ApprovalStateCalculator}, and checks the
 * matching rules the fixtures do not reach.
 *
 * @version $Id$
 */
class ApprovalStateCalculatorTest
{
    private static final FixtureLoader FIXTURES = FixtureLoader.load("state.yaml");

    private static final Set<String> KNOWN_KEYS = Set.of("underApproval", "latestApprovedVersion",
        "awaitingApproval", "archived", "statuses", "approvals", "defaultVersion", "coveredBy", "decidedBy");

    static Stream<Arguments> deriveState()
    {
        return FIXTURES.arguments("deriveState");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("deriveState")
    @SuppressWarnings("unchecked")
    void deriveState(String id, Map<String, Object> fixture)
    {
        List<VersionInfo> history = FixtureLoader.history(FIXTURES.input(fixture, "history"));
        List<ApprovalEvent> events = FixtureLoader.events(FIXTURES.input(fixture, "events"), history);

        ApprovalState state = ApprovalStateCalculator.compute(history, events);

        Map<String, Object> expected = FixtureLoader.expected(fixture);
        // Every field the fixture lists is asserted, and an unknown one fails, so no fixture key goes unchecked.
        assertTrue(KNOWN_KEYS.containsAll(expected.keySet()), "unknown expected keys in " + expected.keySet());
        if (expected.containsKey("underApproval")) {
            assertEquals(expected.get("underApproval"), state.isUnderApproval(), "underApproval");
        }
        if (expected.containsKey("latestApprovedVersion")) {
            assertEquals(expected.get("latestApprovedVersion"), state.getLatestApprovedVersion(),
                "latestApprovedVersion");
        }
        if (expected.containsKey("awaitingApproval")) {
            assertEquals(expected.get("awaitingApproval"), state.getAwaitingApproval(), "awaitingApproval");
        }
        if (expected.containsKey("archived")) {
            assertEquals(expected.get("archived"), state.isArchived(), "archived");
        }
        if (expected.containsKey("statuses")) {
            Map<String, String> statuses = new LinkedHashMap<>();
            state.getStatuses().forEach((version, status) -> statuses.put(version, status.name().toLowerCase(
                Locale.ROOT)));
            // Entry order too: statuses are listed in history order (1.9 before 1.10).
            assertEquals(List.copyOf(((Map<String, String>) expected.get("statuses")).entrySet()),
                List.copyOf(statuses.entrySet()), "statuses");
        }
        if (expected.containsKey("approvals")) {
            assertEquals(expected.get("approvals"), state.getApprovals().stream()
                .map(ApprovalState.Range::getApprovedVersion).collect(Collectors.toList()), "approvals, in history order");
        }
        if (expected.containsKey("defaultVersion")) {
            assertEquals(expected.get("defaultVersion"), state.getDefaultVersion(), "defaultVersion");
        }
        if (expected.containsKey("coveredBy")) {
            Map<String, String> coveredBy = (Map<String, String>) expected.get("coveredBy");
            for (VersionInfo version : history) {
                ApprovalState.Range range = state.getCoveringApproval(version.getNumber());
                assertEquals(coveredBy.get(version.getNumber()), range == null ? null : range.getApprovedVersion(),
                    "covering approval of " + version.getNumber());
            }
        }
        if (expected.containsKey("decidedBy")) {
            Map<String, String> decidedBy = (Map<String, String>) expected.get("decidedBy");
            for (VersionInfo version : history) {
                ApprovalEvent event = state.getDecidingEvent(version.getNumber());
                assertEquals(decidedBy.get(version.getNumber()),
                    event == null ? null : event.getAction().getValue() + " " + event.getVersionNumber(),
                    "deciding event of " + version.getNumber());
            }
        }
    }

    @Test
    void versionDatesMatchToTheSecond()
    {
        Date stored = new Date(1_790_000_000_000L);
        VersionInfo version = new VersionInfo("1.1", new Date(1_790_000_000_999L));

        assertTrue(version.matches("1.1", stored), "milliseconds dropped by a database still match");
        assertFalse(version.matches("1.1", new Date(1_790_000_001_000L)), "another second does not");
        assertFalse(version.matches("1.2", stored), "another number does not");
        assertFalse(version.matches("1.1", null), "a missing date does not");
    }

    @Test
    void eventsCountInObjectNumberOrderWhateverTheListOrder()
    {
        Date date = new Date(1_790_000_000_000L);
        List<VersionInfo> history = List.of(new VersionInfo("1.1", date));
        // Listed out of order: the archive (number 2) is written after the restore (number 1).
        List<ApprovalEvent> events = List.of(
            ApprovalEvent.builder(ApprovalAction.ARCHIVE).number(2).build(),
            ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", date).build(),
            ApprovalEvent.builder(ApprovalAction.RESTORE).number(1).build());

        assertTrue(ApprovalStateCalculator.compute(history, events).isArchived());
    }

    @Test
    void unknownActionChangesNothing()
    {
        Date date = new Date(1_790_000_000_000L);
        List<VersionInfo> history = List.of(new VersionInfo("1.1", date));
        List<ApprovalEvent> events = List.of(
            ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", date).build(),
            ApprovalEvent.builder(ApprovalAction.fromValue("reapprove")).number(1).version("1.1", date).build());

        ApprovalState state = ApprovalStateCalculator.compute(history, events);

        assertEquals(ApprovalStatus.DRAFT, state.getStatus("1.1"));
    }

    @Test
    void rangeEndingBeforeItsVersionCoversOnlyTheApprovedVersion()
    {
        Date date = new Date(1_790_000_000_000L);
        List<VersionInfo> history = List.of(new VersionInfo("1.1", date), new VersionInfo("1.2", date));
        List<ApprovalEvent> events = List.of(
            ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", date).build(),
            ApprovalEvent.builder(ApprovalAction.APPROVE).number(1).version("1.2", date).toVersion("1.1").build());

        ApprovalState state = ApprovalStateCalculator.compute(history, events);

        assertEquals("1.2", state.getDefaultVersion());
        assertEquals(ApprovalStatus.DRAFT, state.getStatus("1.1"));
    }
}
