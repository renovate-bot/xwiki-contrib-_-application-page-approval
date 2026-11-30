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

import java.util.List;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.context.concurrent.ContextStoreManager;
import org.xwiki.job.Job;
import org.xwiki.job.JobExecutor;
import org.xwiki.job.JobStatusStore;
import org.xwiki.job.event.status.JobStatus;
import org.xwiki.model.reference.WikiReference;

/**
 * Starts a wiki's initialization job and finds its last status. Callers check rights first.
 *
 * @version $Id$
 */
@Component(roles = Initializations.class)
@Singleton
public class Initializations
{
    @Inject
    private JobExecutor jobExecutor;

    @Inject
    private JobStatusStore jobStatusStore;

    @Inject
    private ContextStoreManager contextStore;

    /**
     * @param wiki the wiki whose pages the job enters
     * @return the started job, which runs as the current user, whom the approve events name; the run already in
     *     progress when there is one, since a second run would only race it for the report and the class list
     * @throws Exception when the job cannot be started
     */
    public Job start(WikiReference wiki) throws Exception
    {
        Job running = this.jobExecutor.getJob(InitializationRequest.id(wiki));
        if (running != null && running.getStatus() != null
            && running.getStatus().getState() != JobStatus.State.FINISHED) {
            return running;
        }
        InitializationRequest request = new InitializationRequest(wiki);
        request.setContext(this.contextStore.save(List.of("wiki", "user")));
        return this.jobExecutor.execute(InitializationJob.JOB_TYPE, request);
    }

    /**
     * @param wiki a wiki
     * @return the status of its running or last initialization job, or {@code null} when none ran
     */
    public InitializationStatus getStatus(WikiReference wiki)
    {
        List<String> id = InitializationRequest.id(wiki);
        Job job = this.jobExecutor.getJob(id);
        JobStatus status = job != null ? job.getStatus() : this.jobStatusStore.getJobStatus(id);
        return status instanceof InitializationStatus ? (InitializationStatus) status : null;
    }
}
