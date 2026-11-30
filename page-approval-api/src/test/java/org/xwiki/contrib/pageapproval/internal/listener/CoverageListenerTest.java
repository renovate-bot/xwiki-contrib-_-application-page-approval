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
package org.xwiki.contrib.pageapproval.internal.listener;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.xwiki.contrib.pageapproval.ApprovalStatus;
import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalConfiguration;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.FixtureLoader;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.RecordsMapper;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.contrib.pageapproval.internal.VersionHistory;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.contrib.pageapproval.internal.WhitelistComparator;
import org.xwiki.contrib.pageapproval.internal.WriteMode;
import org.xwiki.bridge.event.DocumentUpdatedEvent;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Runs the {@code onSave} fixtures of {@code state.yaml} through {@link CoverageListener}, with the real records
 * store; the history and the version comparison are mocked from each fixture.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
@ComponentList({ApprovalRecords.class, RecordsMapper.class, ApprovalWriteMarker.class})
class CoverageListenerTest
{
    private static final FixtureLoader FIXTURES = FixtureLoader.load("state.yaml");

    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final Set<DocumentReference> WHITELIST =
        Set.of(new DocumentReference(TestClasses.WIKI, "Custom", "SeenByClass"));

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private CoverageListener listener;

    @MockComponent
    private VersionHistory versionHistory;

    @MockComponent
    private WhitelistComparator comparator;

    @MockComponent
    private ApprovalConfiguration configuration;

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    private ApprovalRecords approvalRecords;

    @BeforeEach
    void setUp() throws Exception
    {
        TestClasses.declare(this.oldcore);
        this.approvalRecords = this.oldcore.getMocker().getInstance(ApprovalRecords.class);
        this.oldcore.getSpyXWiki().saveDocument(new XWikiDocument(PAGE), this.oldcore.getXWikiContext());
        // A distinctive list: a comparison made with any other list answers false.
        when(this.configuration.getWhitelistedClasses()).thenReturn(WHITELIST);
    }

    static Stream<Arguments> onSave()
    {
        return FIXTURES.arguments("onSave");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("onSave")
    @SuppressWarnings("unchecked")
    void onSave(String id, Map<String, Object> fixture) throws Exception
    {
        List<VersionInfo> history = FixtureLoader.history(FIXTURES.input(fixture, "history"));
        seed(history, FixtureLoader.events(FIXTURES.input(fixture, "events"), history));
        Map<String, Object> save = (Map<String, Object>) FIXTURES.input(fixture, "save");
        XWikiDocument saved = save(history, (String) save.get("number"), (Boolean) save.get("whitelisted"),
            FixtureLoader.date(save.get("date")));

        this.listener.onEvent(new DocumentUpdatedEvent(PAGE), saved, this.oldcore.getXWikiContext());

        Map<String, String> toVersions = new LinkedHashMap<>();
        for (ApprovalEvent event : this.approvalRecords.load(PAGE).getEvents()) {
            if (event.getAction() == ApprovalAction.APPROVE) {
                toVersions.put(event.getVersionNumber(), event.getToVersion());
            }
        }
        assertEquals(FixtureLoader.expected(fixture).get("toVersion"), toVersions);
    }

    @Test
    void translationIsIgnored() throws Exception
    {
        List<VersionInfo> history = FixtureLoader.history(FIXTURES.input(Map.of(), "history"));
        seed(history, FixtureLoader.events(List.of(Map.of("action", "enter", "versionNumber", "1.1"),
            Map.of("action", "approve", "versionNumber", "1.4", "toVersion", "1.4")), history));
        XWikiDocument saved = save(history, "1.5", true, null);
        saved.setLocale(Locale.FRENCH);

        this.listener.onEvent(new DocumentUpdatedEvent(PAGE), saved, this.oldcore.getXWikiContext());

        verify(this.comparator, never()).isWhitelisted(any(), any(), any());
        assertEquals("1.4", lastApproval().getToVersion());
    }

    @Test
    void aSaveRemovingTheWorkflowClassObjectKeepsThePageUnderApproval() throws Exception
    {
        // Removing a page's workflow class objects does not take it out of the workflow.
        DocumentReference ficheClass = new DocumentReference(TestClasses.WIKI, "Demandes", "FicheClass");
        when(this.configuration.getWorkflowClasses()).thenReturn(Set.of(ficheClass));
        List<VersionInfo> history = FixtureLoader.history(FIXTURES.input(Map.of(), "history"));
        seed(history, FixtureLoader.events(List.of(Map.of("action", "enter", "versionNumber", "1.1"),
            Map.of("action", "approve", "versionNumber", "1.4", "toVersion", "1.4")), history));
        int events = this.approvalRecords.load(PAGE).getEvents().size();
        XWikiDocument saved = save(history, "1.5", false, null);
        BaseObject fiche = new BaseObject();
        fiche.setXClassReference(ficheClass);
        saved.getOriginalDocument().addXObject(fiche);

        this.listener.onEvent(new DocumentUpdatedEvent(PAGE), saved, this.oldcore.getXWikiContext());

        Records after = this.approvalRecords.load(PAGE);
        assertEquals(events, after.getEvents().size(), "the records are untouched");
        ApprovalState state = ApprovalStateCalculator.compute(this.versionHistory.get(saved), after.getEvents());
        assertTrue(state.isUnderApproval());
        assertEquals(ApprovalStatus.DRAFT, state.getStatus("1.5"));
        assertEquals("1.4", state.getLatestApprovedVersion());
    }

    @Test
    void lockedRecordsLeaveTheRangeShort() throws Exception
    {
        List<VersionInfo> history = FixtureLoader.history(FIXTURES.input(Map.of(), "history"));
        seed(history, FixtureLoader.events(List.of(Map.of("action", "enter", "versionNumber", "1.1"),
            Map.of("action", "approve", "versionNumber", "1.4", "toVersion", "1.4")), history));
        XWikiDocument saved = save(history, "1.5", true, null);
        java.util.concurrent.CountDownLatch inside = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread holder = new Thread(() -> this.approvalRecords.withLock(PAGE, WriteMode.REPORT, () -> {
            inside.countDown();
            release.await();
            return null;
        }));
        holder.start();
        inside.await();
        long start = System.currentTimeMillis();
        try {
            // The coverage write waits two seconds at most, then gives up: the saved version stays a draft.
            this.listener.onEvent(new DocumentUpdatedEvent(PAGE), saved, this.oldcore.getXWikiContext());
            assertTrue(System.currentTimeMillis() - start < 10_000, "a coverage write never waits like a REPORT one");
        } finally {
            release.countDown();
            holder.join();
        }

        assertEquals("1.4", lastApproval().getToVersion());
        assertEquals("Failed to extend the approval of [xwiki:Demandes.Fiche1.WebHome] to version [1.5]; that version"
            + " is a draft.", this.logCapture.getMessage(0));
    }

    private void seed(List<VersionInfo> history, List<ApprovalEvent> events) throws Exception
    {
        when(this.versionHistory.get(any())).thenReturn(history);
        this.approvalRecords.update(PAGE, current -> current.withEvents(events), WriteMode.REPORT, "seed");
    }

    /**
     * A save of a new version after the history's last, as XWiki passes it: the saved document with the previous
     * version as its original document.
     */
    private XWikiDocument save(List<VersionInfo> history, String number, boolean whitelisted, java.util.Date date)
        throws Exception
    {
        List<VersionInfo> after = new ArrayList<>(history);
        after.add(new VersionInfo(number, date == null ? new java.util.Date() : date));
        when(this.versionHistory.get(any())).thenReturn(after);
        XWikiDocument previous = new XWikiDocument(PAGE);
        previous.setVersion(history.get(history.size() - 1).getNumber());
        XWikiDocument saved = new XWikiDocument(PAGE);
        saved.setVersion(number);
        saved.setOriginalDocument(previous);
        when(this.comparator.isWhitelisted(eq(previous), eq(saved), eq(WHITELIST))).thenReturn(whitelisted);
        return saved;
    }

    private ApprovalEvent lastApproval() throws Exception
    {
        Records records = this.approvalRecords.load(PAGE);
        ApprovalEvent approval = null;
        for (ApprovalEvent event : records.getEvents()) {
            if (event.getAction() == ApprovalAction.APPROVE) {
                approval = event;
            }
        }
        return approval;
    }

    @Test
    void receivesTheUpdatesOfEveryPage()
    {
        assertTrue(listensTo(new DocumentUpdatedEvent(PAGE)));
        assertTrue(listensTo(new DocumentUpdatedEvent(new DocumentReference(TestClasses.WIKI, "Other", "WebHome"))));
    }

    /**
     * @return whether the listener receives the event: a listener gets only the events it registered
     */
    private boolean listensTo(org.xwiki.observation.event.Event event)
    {
        return this.listener.getEvents().stream().anyMatch(registered -> registered.matches(event));
    }
}
