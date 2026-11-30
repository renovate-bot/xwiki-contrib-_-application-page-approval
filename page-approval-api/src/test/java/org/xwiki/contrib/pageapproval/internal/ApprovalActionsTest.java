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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.xwiki.contrib.pageapproval.ApprovalException;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.ContextualAuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.user.CurrentUserReference;
import org.xwiki.user.UserReference;
import org.xwiki.user.UserReferenceResolver;

import com.xpn.xwiki.doc.DocumentRevisionProvider;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Runs the fixtures of {@code actions.yaml} through {@link ApprovalActions}, with the real records store and range
 * extension; the history, the version comparison and the read restriction's page are mocked from each fixture.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
@ComponentList({ApprovalRecords.class, RecordsMapper.class, ApprovalRangeExtension.class,
    ApprovalWriteMarker.class})
class ApprovalActionsTest
{
    private static final FixtureLoader FIXTURES = FixtureLoader.load("actions.yaml");

    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final DocumentReference CHILD =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "Approvals");

    /**
     * The number a fixture's restriction carries before the action.
     */
    private static final Records.Restriction RESTRICTION = TestClasses.restriction(7);

    /**
     * The page's author, whose rights its object code runs with.
     */
    private static final DocumentReference OWNER = new DocumentReference(TestClasses.WIKI, "XWiki", "Owner");

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private ApprovalActions actions;

    @MockComponent
    private ContextualAuthorizationManager authorization;

    @MockComponent
    private VersionHistory versionHistory;

    @MockComponent
    private WhitelistComparator comparator;

    @MockComponent
    private DocumentRevisionProvider revisionProvider;

    @MockComponent
    private ApprovalConfiguration configuration;

    @MockComponent
    private ReadRestriction readRestriction;

    @MockComponent
    private UserReferenceResolver<CurrentUserReference> currentUserResolver;

    private final UserReference archiver = mock(UserReference.class);

    private ApprovalRecords approvalRecords;

    @BeforeEach
    void setUp() throws Exception
    {
        TestClasses.declare(this.oldcore);
        this.approvalRecords = this.oldcore.getMocker().getInstance(ApprovalRecords.class);
        when(this.configuration.getWhitelistedClasses()).thenReturn(Set.of());
        when(this.currentUserResolver.resolve(CurrentUserReference.INSTANCE)).thenReturn(this.archiver);
        when(this.revisionProvider.getRevision(any(XWikiDocument.class), anyString())).thenAnswer(invocation -> {
            XWikiDocument revision = new XWikiDocument(PAGE);
            revision.setVersion(invocation.getArgument(1));
            return revision;
        });
    }

    static Stream<Arguments> fixtures()
    {
        return Stream.of("submitForApproval", "approveVersion", "rejectVersion", "archive", "restore")
            .flatMap(FIXTURES::arguments);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    @SuppressWarnings("unchecked")
    void action(String id, Map<String, Object> fixture) throws Exception
    {
        List<VersionInfo> history = FixtureLoader.history(FIXTURES.input(fixture, "history"));
        boolean restricted = (Boolean) FIXTURES.input(fixture, "restriction");
        seed(fixture, history, restricted);
        int seeded = this.approvalRecords.load(PAGE).getEvents().size();
        String versionBefore = page().getVersion();
        Map<String, Object> expected = FixtureLoader.expected(fixture);

        if (Boolean.TRUE.equals(expected.get("ok"))) {
            Date before = new Date(System.currentTimeMillis() / 1000 * 1000);
            act(fixture);
            Date afterAct = new Date();
            Records after = this.approvalRecords.load(PAGE);
            List<Map<String, Object>> recorded = (List<Map<String, Object>>) expected.get("recorded");
            List<ApprovalEvent> added = after.getEvents().subList(seeded, after.getEvents().size());
            assertEquals(recorded.size(), added.size(), "events recorded");
            for (int index = 0; index < recorded.size(); index++) {
                assertEvent(recorded.get(index), added.get(index));
                // Every event records the caller and the action's time (the header of actions.yaml).
                assertEquals(this.oldcore.getXWikiContext().getUserReference(), added.get(index).getUser(), "user");
                Date date = added.get(index).getDate();
                assertTrue(!date.before(before) && !date.after(afterAct), "date");
            }
            if (Set.of("archive", "restore").contains(fixture.get("flow"))) {
                // The archiver is the original metadata author only: the page's code keeps its effective author.
                assertEquals(OWNER, page().getAuthorReference(), "effective metadata author kept");
                assertEquals(this.archiver, page().getAuthors().getOriginalMetadataAuthor(), "archiver shown");
            } else {
                // The records live on the Approvals child: submit, approve and reject never save the page.
                assertEquals(versionBefore, page().getVersion(), "the approvable page is not saved");
            }
            assertSummary((Map<String, Object>) expected.get("summary"), after.getSummary());
            assertRestriction(expected, restricted, after);
            if (expected.containsKey("hidden")) {
                assertEquals(expected.get("hidden"), page().isHidden(), "hidden");
            }
        } else {
            boolean hiddenBefore = page().isHidden();
            ApprovalException failure = assertThrows(ApprovalException.class, () -> act(fixture));
            assertEquals(((String) expected.get("reason")).toUpperCase(Locale.ROOT).replace('-', '_'),
                failure.getReason().name());
            assertEquals(seeded, this.approvalRecords.load(PAGE).getEvents().size(), "nothing recorded");
            assertEquals(hiddenBefore, page().isHidden(), "the page is unchanged");
            assertEquals(versionBefore, page().getVersion(), "the page is not saved");
            verify(this.readRestriction, never()).remove(any(), any());
        }
    }

    @Test
    void approvalRecordedBeforeAFailedLiftKeepsTheRestriction() throws Exception
    {
        List<VersionInfo> history = FixtureLoader.history(FIXTURES.input(Map.of(), "history"));
        when(this.versionHistory.get(any())).thenReturn(history);
        savePage(history, false);
        this.approvalRecords.update(PAGE, current -> current.withEvents(FixtureLoader.events(List.of(
            Map.of("action", "enter", "versionNumber", "1.1"), Map.of("action", "submit", "versionNumber", "1.4")),
            history)).withSummary(Records.Summary.EMPTY.withRestriction(RESTRICTION)), WriteMode.REPORT, "seed");
        when(this.authorization.hasAccess(Right.EDIT, CHILD)).thenReturn(true);
        when(this.readRestriction.remove(PAGE, RESTRICTION)).thenThrow(new IllegalStateException("store down"));

        ApprovalException failure =
            assertThrows(ApprovalException.class, () -> this.actions.approve(PAGE, "1.4", null));

        assertEquals(ApprovalException.Reason.WRITE_FAILED, failure.getReason());
        Records after = this.approvalRecords.load(PAGE);
        assertEquals(ApprovalAction.APPROVE, after.getEvents().get(after.getEvents().size() - 1).getAction());
        assertEquals(RESTRICTION, after.getSummary().getRestriction(),
            "the summary still names the restriction, which a hand edit can then lift");
    }

    @Test
    void approvalThatLiftsNothingKeepsTheRestriction() throws Exception
    {
        List<VersionInfo> history = FixtureLoader.history(FIXTURES.input(Map.of(), "history"));
        when(this.versionHistory.get(any())).thenReturn(history);
        savePage(history, false);
        this.approvalRecords.update(PAGE, current -> current.withEvents(FixtureLoader.events(List.of(
            Map.of("action", "enter", "versionNumber", "1.1"), Map.of("action", "submit", "versionNumber", "1.4")),
            history)).withSummary(Records.Summary.EMPTY.withRestriction(RESTRICTION)), WriteMode.REPORT, "seed");
        when(this.authorization.hasAccess(Right.EDIT, CHILD)).thenReturn(true);
        // The object at its number is not the restriction, which ReadRestriction leaves in place.
        when(this.readRestriction.remove(PAGE, RESTRICTION)).thenReturn(RESTRICTION);

        this.actions.approve(PAGE, "1.4", null);

        Records.Summary after = this.approvalRecords.load(PAGE).getSummary();
        assertTrue(after.isApproved());
        assertEquals(RESTRICTION, after.getRestriction(), "so that a later approval tries again");
    }

    @SuppressWarnings("unchecked")
    private void seed(Map<String, Object> fixture, List<VersionInfo> history, boolean restricted) throws Exception
    {
        when(this.versionHistory.get(any())).thenReturn(history);
        savePage(history, (Boolean) FIXTURES.input(fixture, "hidden"));
        List<ApprovalEvent> events = FixtureLoader.events(FIXTURES.input(fixture, "events"), history);
        if (!events.isEmpty()) {
            this.approvalRecords.update(PAGE, current -> current.withEvents(events)
                .withSummary(Records.Summary.EMPTY.withRestriction(restricted ? RESTRICTION : null)),
                WriteMode.REPORT, "seed");
        }
        Map<String, Object> caller = (Map<String, Object>) FIXTURES.input(fixture, "caller");
        when(this.authorization.hasAccess(Right.EDIT, PAGE)).thenReturn((Boolean) caller.get("edit"));
        when(this.authorization.hasAccess(Right.EDIT, CHILD)).thenReturn((Boolean) caller.get("approver"));
        String user = (String) caller.getOrDefault("user", "XWiki.Caller");
        this.oldcore.getXWikiContext().setUserReference(
            new DocumentReference(TestClasses.WIKI, "XWiki", user.substring(user.indexOf('.') + 1)));
        List<String> whitelisted = (List<String>) FIXTURES.input(fixture, "whitelisted");
        when(this.comparator.isWhitelisted(any(), any(), any())).thenAnswer(
            invocation -> whitelisted.contains(((XWikiDocument) invocation.getArgument(1)).getVersion()));
    }

    private void savePage(List<VersionInfo> history, boolean hidden) throws Exception
    {
        XWikiDocument page = new XWikiDocument(PAGE);
        page.setHidden(hidden);
        page.setAuthorReference(OWNER);
        // The actions read the current version from the (mocked) history, not from the document.
        this.oldcore.getSpyXWiki().saveDocument(page, this.oldcore.getXWikiContext());
    }

    private void act(Map<String, Object> fixture)
    {
        String version = (String) FIXTURES.input(fixture, "version");
        String comment = (String) FIXTURES.input(fixture, "comment");
        switch ((String) fixture.get("flow")) {
            case "submitForApproval":
                this.actions.submit(PAGE, version, comment);
                break;
            case "approveVersion":
                this.actions.approve(PAGE, version, comment);
                break;
            case "rejectVersion":
                this.actions.reject(PAGE, version, comment);
                break;
            case "archive":
                this.actions.archive(PAGE, comment);
                break;
            default:
                this.actions.restore(PAGE, comment);
        }
    }

    private void assertEvent(Map<String, Object> expected, ApprovalEvent actual)
    {
        assertEquals(expected.get("action"), actual.getAction().getValue());
        assertEquals(expected.get("versionNumber"), actual.getVersionNumber());
        if (expected.containsKey("versionDate")) {
            assertTrue(VersionInfo.sameSecond(FixtureLoader.date(expected.get("versionDate")),
                actual.getVersionDate()), "version date");
        } else {
            assertNull(actual.getVersionDate());
        }
        assertEquals(expected.get("toVersion"), actual.getToVersion());
        assertEquals(expected.get("comment"), actual.getComment());
    }

    private void assertSummary(Map<String, Object> expected, Records.Summary actual)
    {
        assertEquals(expected.get("approved"), actual.isApproved(), "approved");
        String candidate = (String) expected.get("candidateVersion");
        assertEquals(candidate == null || candidate.isEmpty() ? null : candidate, actual.getCandidateVersion());
        assertEquals(expected.get("archived"), actual.isArchived(), "archived");
    }

    private void assertRestriction(Map<String, Object> expected, boolean before, Records after) throws Exception
    {
        boolean restrictedAfter = expected.containsKey("restriction") ? (Boolean) expected.get("restriction") : before;
        if (restrictedAfter) {
            verify(this.readRestriction, never()).remove(any(), any());
            assertEquals(RESTRICTION, after.getSummary().getRestriction());
        } else {
            if (before) {
                verify(this.readRestriction).remove(eq(PAGE), eq(RESTRICTION));
            }
            assertNull(after.getSummary().getRestriction());
        }
    }

    private XWikiDocument page() throws Exception
    {
        return this.oldcore.getSpyXWiki().getDocument(PAGE, this.oldcore.getXWikiContext());
    }
}
