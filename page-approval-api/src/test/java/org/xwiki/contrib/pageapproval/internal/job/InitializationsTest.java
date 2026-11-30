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
package org.xwiki.contrib.pageapproval.internal.job;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.xwiki.context.concurrent.ContextStoreManager;
import org.xwiki.job.Job;
import org.xwiki.job.JobExecutor;
import org.xwiki.job.JobStatusStore;
import org.xwiki.job.Request;
import org.xwiki.job.event.status.JobStatus;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link Initializations}: the job runs as the user who started it, in that user's wiki.
 *
 * @version $Id$
 */
@ComponentTest
class InitializationsTest
{
    private static final WikiReference WIKI = new WikiReference("sub");

    @InjectMockComponents
    private Initializations initializations;

    @MockComponent
    private JobExecutor jobExecutor;

    @MockComponent
    private JobStatusStore jobStatusStore;

    @MockComponent
    private ContextStoreManager contextStore;

    @Test
    void theJobCarriesTheStartingUserAndWiki() throws Exception
    {
        Map<String, Serializable> saved = Map.of("wiki", "sub", "user", "xwiki:XWiki.Admin");
        when(this.contextStore.save(List.of("wiki", "user"))).thenReturn(saved);
        Job job = mock(Job.class);
        ArgumentCaptor<Request> request = ArgumentCaptor.forClass(Request.class);
        when(this.jobExecutor.execute(eq(InitializationJob.JOB_TYPE), request.capture())).thenReturn(job);

        assertEquals(job, this.initializations.start(WIKI));

        assertEquals(List.of("approval", "initialization", "sub"), request.getValue().getId());
        assertEquals(saved, ((InitializationRequest) request.getValue()).getContext());
    }

    @Test
    void aRunInProgressIsReturnedRatherThanStartedTwice() throws Exception
    {
        Job running = mock(Job.class);
        JobStatus status = mock(JobStatus.class);
        when(status.getState()).thenReturn(JobStatus.State.RUNNING);
        when(running.getStatus()).thenReturn(status);
        when(this.jobExecutor.getJob(InitializationRequest.id(WIKI))).thenReturn(running);

        assertEquals(running, this.initializations.start(WIKI));

        verify(this.jobExecutor, org.mockito.Mockito.never()).execute(eq(InitializationJob.JOB_TYPE),
            org.mockito.ArgumentMatchers.any());
    }

    @Test
    void theStatusIsTheRunningJobsOrTheStoredOne()
    {
        List<String> id = InitializationRequest.id(WIKI);
        InitializationStatus stored = mock(InitializationStatus.class);
        when(this.jobStatusStore.getJobStatus(id)).thenReturn(stored);
        assertEquals(stored, this.initializations.getStatus(WIKI));

        Job running = mock(Job.class);
        InitializationStatus current = mock(InitializationStatus.class);
        when(running.getStatus()).thenReturn(current);
        when(this.jobExecutor.getJob(id)).thenReturn(running);
        assertEquals(current, this.initializations.getStatus(WIKI));

        when(running.getStatus()).thenReturn(mock(JobStatus.class));
        assertNull(this.initializations.getStatus(WIKI));
        verify(this.jobExecutor, org.mockito.Mockito.times(3)).getJob(id);
    }
}
