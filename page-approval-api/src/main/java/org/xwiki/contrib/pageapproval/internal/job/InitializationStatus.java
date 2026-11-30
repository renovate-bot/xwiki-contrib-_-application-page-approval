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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.xwiki.job.DefaultJobStatus;
import org.xwiki.job.event.status.JobStatus;
import org.xwiki.logging.LoggerManager;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.observation.ObservationManager;

/**
 * The initialization job's report: the pages it entered, approved as is; the pages it skipped, already
 * under approval; and the pages it reported without entering them: terminal pages, and pages not under approval for
 * another reason (a failed entry, a workflow class object added after creation).
 *
 * @version $Id$
 */
public class InitializationStatus extends DefaultJobStatus<InitializationRequest>
{
    private final List<DocumentReference> entered = Collections.synchronizedList(new ArrayList<>());

    private final List<DocumentReference> skipped = Collections.synchronizedList(new ArrayList<>());

    private final List<DocumentReference> reported = Collections.synchronizedList(new ArrayList<>());

    /**
     * @param jobType the job type
     * @param request the request
     * @param parentJobStatus the status of the job that started this one, or {@code null}
     * @param observationManager the observation manager
     * @param loggerManager the logger manager
     */
    public InitializationStatus(String jobType, InitializationRequest request, JobStatus parentJobStatus,
        ObservationManager observationManager, LoggerManager loggerManager)
    {
        super(jobType, request, parentJobStatus, observationManager, loggerManager);
    }

    /**
     * @return the pages entered, approved as is
     */
    public List<DocumentReference> getEntered()
    {
        return copy(this.entered);
    }

    /**
     * @return the pages skipped, already under approval
     */
    public List<DocumentReference> getSkipped()
    {
        return copy(this.skipped);
    }

    /**
     * @return the pages reported without being entered
     */
    public List<DocumentReference> getReported()
    {
        return copy(this.reported);
    }

    /**
     * A status read back from the job status store is rebuilt by XStream, which runs neither the constructor nor the
     * field initializers: a list the stored status lacks, because it was saved before the list existed or under
     * another name ({@code listed} before {@code reported}), comes back {@code null}, and {@code List.copyOf} would
     * throw on it.
     */
    private static List<DocumentReference> copy(List<DocumentReference> pages)
    {
        return pages == null ? List.of() : List.copyOf(pages);
    }

    void entered(DocumentReference page)
    {
        this.entered.add(page);
    }

    void skipped(DocumentReference page)
    {
        this.skipped.add(page);
    }

    void reported(DocumentReference page)
    {
        this.reported.add(page);
    }
}
