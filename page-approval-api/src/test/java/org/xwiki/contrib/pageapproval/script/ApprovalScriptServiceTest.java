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
package org.xwiki.contrib.pageapproval.script;

import java.util.List;

import javax.inject.Provider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.pageapproval.ApprovalException;
import org.xwiki.contrib.pageapproval.ApprovalService;
import org.xwiki.contrib.pageapproval.InitializationReport;
import org.xwiki.contrib.pageapproval.internal.job.InitializationStatus;
import org.xwiki.contrib.pageapproval.internal.job.Initializations;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.job.Job;
import org.xwiki.job.event.status.JobStatus;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the write methods of {@link ApprovalScriptService}.
 *
 * @version $Id$
 */
@ComponentTest
class ApprovalScriptServiceTest
{
    private static final DocumentReference PAGE = new DocumentReference("xwiki", List.of("Demandes", "F1"), "WebHome");

    private static final DocumentReference CHILD =
        new DocumentReference("xwiki", List.of("Demandes", "F1"), "Approvals");

    private static final DocumentReference AUTHOR = new DocumentReference("xwiki", "XWiki", "ScriptAuthor");

    /**
     * The current user: an approver and an editor of the page, viewing a script its author wrote.
     */
    private static final DocumentReference USER = new DocumentReference("xwiki", "XWiki", "Approver");

    private static final WikiReference WIKI = new WikiReference("xwiki");

    @InjectMockComponents
    private ApprovalScriptService scriptService;

    @MockComponent
    private ApprovalService approvalService;

    @MockComponent
    private AuthorizationManager authorizationManager;

    @MockComponent
    private Execution execution;

    @MockComponent
    private Provider<XWikiContext> contextProvider;

    @MockComponent
    private Initializations initializations;

    @BeforeEach
    void setUp()
    {
        XWikiContext xcontext = mock(XWikiContext.class);
        when(xcontext.getAuthorReference()).thenReturn(AUTHOR);
        when(xcontext.getUserReference()).thenReturn(USER);
        when(xcontext.getWikiReference()).thenReturn(WIKI);
        when(this.authorizationManager.hasAccess(Right.EDIT, USER, PAGE)).thenReturn(true);
        when(this.authorizationManager.hasAccess(Right.EDIT, USER, CHILD)).thenReturn(true);
        when(this.contextProvider.get()).thenReturn(xcontext);
        when(this.execution.getContext()).thenReturn(new ExecutionContext());
    }

    @Test
    void writesWhenTheScriptAuthorHasTheRight()
    {
        when(this.authorizationManager.hasAccess(Right.EDIT, AUTHOR, CHILD)).thenReturn(true);

        assertTrue(this.scriptService.approveVersion(PAGE, "1.4", "ok"));

        verify(this.approvalService).approveVersion(PAGE, "1.4", "ok");
        assertNull(this.scriptService.getLastError());
    }

    @Test
    void refusesWhenTheScriptAuthorIsNotAnApprover()
    {
        // The current user may be an approver; a script a contributor wrote still cannot act as them.
        when(this.authorizationManager.hasAccess(Right.EDIT, AUTHOR, PAGE)).thenReturn(true);

        assertFalse(this.scriptService.approveVersion(PAGE, "1.4", null));
        assertFalse(this.scriptService.archive(PAGE, null));

        verify(this.approvalService, never()).approveVersion(any(), any(), any());
        verify(this.approvalService, never()).archive(any(), any());
        assertEquals(ApprovalException.Reason.NOT_ALLOWED, this.scriptService.getLastError().getReason());
    }

    @Test
    void submitNeedsTheScriptAuthorsEditRightOnThePage()
    {
        when(this.authorizationManager.hasAccess(Right.EDIT, AUTHOR, CHILD)).thenReturn(true);

        assertFalse(this.scriptService.submitForApproval(PAGE, "1.4", null));

        when(this.authorizationManager.hasAccess(Right.EDIT, AUTHOR, PAGE)).thenReturn(true);
        assertTrue(this.scriptService.submitForApproval(PAGE, "1.4", null));
        verify(this.approvalService).submitForApproval(PAGE, "1.4", null);
    }

    @Test
    void missingOrTerminalPageIsRefusedWithoutAnException()
    {
        DocumentReference terminal = new DocumentReference("xwiki", List.of("Demandes", "F1"), "Notes");

        assertFalse(this.scriptService.approveVersion(null, "1.4", null));
        assertEquals(ApprovalException.Reason.NOT_UNDER_APPROVAL, this.scriptService.getLastError().getReason());
        assertFalse(this.scriptService.approveVersion(terminal, "1.4", null));
        assertEquals(ApprovalException.Reason.NOT_UNDER_APPROVAL, this.scriptService.getLastError().getReason());
        verify(this.approvalService, never()).approveVersion(any(), any(), any());
    }

    @Test
    void serviceFailureIsKeptForGetLastError()
    {
        when(this.authorizationManager.hasAccess(Right.EDIT, AUTHOR, CHILD)).thenReturn(true);
        doThrow(new ApprovalException(ApprovalException.Reason.NOT_AWAITING_APPROVAL, "no candidate"))
            .when(this.approvalService).rejectVersion(PAGE, "1.3", null);

        assertFalse(this.scriptService.rejectVersion(PAGE, "1.3", null));
        assertEquals(ApprovalException.Reason.NOT_AWAITING_APPROVAL, this.scriptService.getLastError().getReason());

        assertTrue(this.scriptService.restore(PAGE, null));
        assertNull(this.scriptService.getLastError(), "a successful write clears the previous failure");
    }

    @Test
    void theInitializationJobStartsOnlyForAWikiAdminRunningAWikiAdminsScript() throws Exception
    {
        Job job = mock(Job.class);
        when(this.initializations.start(WIKI)).thenReturn(job);
        when(this.authorizationManager.hasAccess(Right.ADMIN, USER, WIKI)).thenReturn(true);

        // A contributor's script viewed by an admin.
        assertFalse(this.scriptService.startInitialization());
        assertEquals(ApprovalException.Reason.NOT_ALLOWED, this.scriptService.getLastError().getReason());

        when(this.authorizationManager.hasAccess(Right.ADMIN, AUTHOR, WIKI)).thenReturn(true);
        assertTrue(this.scriptService.startInitialization());
        assertNull(this.scriptService.getLastError());

        // An admin's script viewed by a contributor.
        when(this.authorizationManager.hasAccess(Right.ADMIN, USER, WIKI)).thenReturn(false);
        assertFalse(this.scriptService.startInitialization());
        assertEquals(ApprovalException.Reason.NOT_ALLOWED, this.scriptService.getLastError().getReason());
        verify(this.initializations).start(WIKI);
    }

    @Test
    void aJobThatCannotStartIsReported() throws Exception
    {
        when(this.authorizationManager.hasAccess(Right.ADMIN, USER, WIKI)).thenReturn(true);
        when(this.authorizationManager.hasAccess(Right.ADMIN, AUTHOR, WIKI)).thenReturn(true);
        when(this.initializations.start(WIKI)).thenThrow(new IllegalStateException("busy"));

        assertFalse(this.scriptService.startInitialization());

        assertEquals(ApprovalException.Reason.WRITE_FAILED, this.scriptService.getLastError().getReason());
    }

    @Test
    void theInitializationReportIsForWikiAdminsOnly()
    {
        InitializationStatus status = mock(InitializationStatus.class);
        when(status.getState()).thenReturn(JobStatus.State.FINISHED);
        when(status.getEntered()).thenReturn(List.of(PAGE));
        when(status.getSkipped()).thenReturn(List.of());
        when(status.getReported()).thenReturn(List.of());
        when(this.initializations.getStatus(WIKI)).thenReturn(status);

        assertNull(this.scriptService.getInitializationStatus());

        when(this.authorizationManager.hasAccess(Right.ADMIN, USER, WIKI)).thenReturn(true);
        // A contributor's script viewed by an admin.
        assertNull(this.scriptService.getInitializationStatus());

        when(this.authorizationManager.hasAccess(Right.ADMIN, AUTHOR, WIKI)).thenReturn(true);
        // A copy, never the mutable job status: a script could otherwise rewrite it.
        InitializationReport report = this.scriptService.getInitializationStatus();
        assertEquals("FINISHED", report.getState());
        assertEquals(List.of(PAGE), report.getEntered());
        assertTrue(report.getSkipped().isEmpty());
        assertTrue(report.getReported().isEmpty());
    }
}
