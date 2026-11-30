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

import java.util.Date;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.bridge.event.DocumentCreatedEvent;
import org.xwiki.bridge.event.DocumentDeletedEvent;
import org.xwiki.bridge.event.DocumentRestoredEvent;
import org.xwiki.bridge.event.DocumentRestoringEvent;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.job.Request;
import org.xwiki.job.event.JobFinishedEvent;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.refactoring.job.CopyRequest;
import org.xwiki.refactoring.job.MoveRequest;
import org.xwiki.refactoring.job.RefactoringJobs;
import org.xwiki.refactoring.job.RestoreRequest;
import org.xwiki.test.LogLevel;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.observation.EventListener;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.mockito.MockitoComponentManager;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link WorkflowEntryListener}: what is not a creation, and the
 * copies that wait for their job.
 *
 * @version $Id$
 */
@OldcoreTest
@ComponentList(JoblessRenames.class)
class WorkflowEntryListenerTest
{
    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final List<String> JOB_ID = List.of("refactoring", "copy", "1");

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    @InjectMockComponents
    private WorkflowEntryListener listener;

    @MockComponent
    private CreatedPages createdPages;

    @MockComponent
    private ApprovalWriteMarker writeMarker;

    @MockComponent
    private JobContext jobContext;

    @MockComponent
    private Execution execution;

    private XWikiDocument page;

    @BeforeEach
    void setUp()
    {
        when(this.execution.getContext()).thenReturn(new ExecutionContext());
        this.page = new XWikiDocument(PAGE);
    }

    @Test
    void aCreatedPageIsHandedOn() throws Exception
    {
        created(this.page);

        verify(this.createdPages).created(this.page);
    }

    @Test
    void ownWritesApprovalsChildrenAndTranslationsAreNotEntered() throws Exception
    {
        when(this.writeMarker.isWriting()).thenReturn(true);
        created(this.page);
        when(this.writeMarker.isWriting()).thenReturn(false);
        created(new XWikiDocument(new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"),
            "Approvals")));
        created(new XWikiDocument(PAGE, Locale.FRENCH));

        verify(this.createdPages, never()).created(any());
    }

    @Test
    void movesRenamesAndRestoreJobsAreNotCreations() throws Exception
    {
        MoveRequest rename = new MoveRequest();
        rename.setJobType(RefactoringJobs.RENAME);
        for (Request request : List.of(new MoveRequest(), rename, new RestoreRequest())) {
            runningJob(request);
            created(this.page);
        }

        verify(this.createdPages, never()).created(any());
    }

    @Test
    void aPageARecycleBinRestoreIsSavingIsNotACreation() throws Exception
    {
        this.listener.onEvent(new DocumentRestoringEvent(PAGE, 3L), this.page, null);
        created(this.page);
        verify(this.createdPages, never()).created(any());

        this.listener.onEvent(new DocumentRestoredEvent(PAGE, 3L), this.page, null);
        created(this.page);
        verify(this.createdPages).created(this.page);
    }

    @Test
    void aRestoreWhoseSaveNeverCameDoesNotHideALaterCreation() throws Exception
    {
        DocumentRestoringEvent cancelled = new DocumentRestoringEvent(PAGE, 3L);
        cancelled.cancel();
        this.listener.onEvent(cancelled, this.page, null);
        created(this.page);

        // A restore's flag is consumed by the creation it covers.
        this.listener.onEvent(new DocumentRestoringEvent(PAGE, 4L), this.page, null);
        created(this.page);
        created(this.page);

        verify(this.createdPages, org.mockito.Mockito.times(2)).created(this.page);
    }

    @Test
    void aRenameMadeWithoutAJobIsNotACreation() throws Exception
    {
        DocumentReference source = new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Old"), "WebHome");
        XWikiDocument renamed = new XWikiDocument(source);
        renamed.setVersion("2.3");
        renamed.setDate(new Date(1_790_000_000_000L));
        XWikiDocument blank = new XWikiDocument(source);
        blank.setOriginalDocument(renamed);
        this.page.setVersion("2.3");
        this.page.setDate(new Date(1_790_000_000_000L));

        // The deletion is recorded by the rename recognizer, a listener of its own.
        EventListener renames = this.componentManager.getInstance(EventListener.class, JoblessRenames.NAME);
        assertTrue(renames.getEvents().stream().anyMatch(registered -> registered.matches(new DocumentDeletedEvent(source))));
        renames.onEvent(new DocumentDeletedEvent(source), blank, null);
        created(this.page);
        verify(this.createdPages, never()).created(any());

        // Another page created in that request, with another date, is a creation.
        XWikiDocument other = new XWikiDocument(new DocumentReference(TestClasses.WIKI, List.of("Demandes", "New"),
            "WebHome"));
        other.setVersion("2.3");
        other.setDate(new Date(1_790_000_001_000L));
        created(other);
        verify(this.createdPages).created(other);
    }

    @Test
    void aCopyThatCopiesChildrenWaitsForItsJob() throws Exception
    {
        CopyRequest deep = copy(PAGE);
        deep.setDeep(true);
        runningJob(deep);
        created(this.page);
        verify(this.createdPages, never()).created(any());

        // Another job ending first leaves the copy waiting.
        this.listener.onEvent(new JobFinishedEvent(List.of("refactoring", "move", "2"), RefactoringJobs.MOVE,
            new MoveRequest()), null, null);
        verify(this.createdPages, never()).copied(any());

        this.listener.onEvent(new JobFinishedEvent(JOB_ID, RefactoringJobs.COPY, deep), null, null);

        verify(this.createdPages).copied(PAGE);
        verify(this.createdPages, never()).created(any());
    }

    @Test
    void aJobWithNoIdEndsQuietly() throws Exception
    {
        this.listener.onEvent(new JobFinishedEvent((List<String>) null, "install", null), null, null);

        verify(this.createdPages, never()).copied(any());
    }

    @Test
    void aCopyOfASpaceWaitsForItsJob() throws Exception
    {
        CopyRequest space = copy(new SpaceReference(TestClasses.WIKI, "Demandes"));
        runningJob(space);
        created(this.page);

        this.listener.onEvent(new JobFinishedEvent(JOB_ID, RefactoringJobs.COPY, space), null, null);

        verify(this.createdPages).copied(PAGE);
    }

    @Test
    void aCopyAsOfOnePageEntersAtOnce() throws Exception
    {
        CopyRequest copyAs = copy(new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche0"), "WebHome"));
        copyAs.setJobType(RefactoringJobs.COPY_AS);
        runningJob(copyAs);

        created(this.page);

        verify(this.createdPages).created(this.page);
    }

    @Test
    void aFailedEntryIsLogged() throws Exception
    {
        doThrow(new IllegalStateException("broken")).when(this.createdPages).created(this.page);

        created(this.page);

        assertEquals("Failed to put [xwiki:Demandes.Fiche1.WebHome] in the approval workflow.",
            this.logCapture.getMessage(0));
    }

    private void created(XWikiDocument document)
    {
        this.listener.onEvent(new DocumentCreatedEvent(document.getDocumentReference()), document, null);
    }

    private void runningJob(Request request)
    {
        Job job = mock(Job.class);
        when(job.getRequest()).thenReturn(request);
        when(this.jobContext.getCurrentJob()).thenReturn(job);
    }

    private static CopyRequest copy(EntityReference source)
    {
        CopyRequest request = new CopyRequest();
        request.setId(JOB_ID);
        request.setEntityReferences(List.of(source));
        return request;
    }

    @Test
    void receivesCreationsRestoresAndJobEnds()
    {
        assertTrue(listensTo(new DocumentCreatedEvent(PAGE)));
        assertTrue(listensTo(new DocumentRestoringEvent(PAGE, 1L)));
        assertTrue(listensTo(new DocumentRestoredEvent(PAGE, 1L)));
        assertTrue(listensTo(new JobFinishedEvent(JOB_ID, RefactoringJobs.COPY, null)));
    }

    /**
     * @return whether the listener receives the event: a listener gets only the events it registered
     */
    private boolean listensTo(org.xwiki.observation.event.Event event)
    {
        return this.listener.getEvents().stream().anyMatch(registered -> registered.matches(event));
    }
}
