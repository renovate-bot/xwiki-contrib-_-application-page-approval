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

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.bridge.event.DocumentCreatedEvent;
import org.xwiki.bridge.event.DocumentRestoredEvent;
import org.xwiki.bridge.event.DocumentRestoringEvent;
import org.xwiki.component.annotation.Component;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.job.Request;
import org.xwiki.job.event.JobFinishedEvent;
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.Event;
import org.xwiki.refactoring.job.CopyRequest;
import org.xwiki.refactoring.job.MoveRequest;
import org.xwiki.refactoring.job.RestoreRequest;

import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Puts a newly created page carrying an object of a workflow class under approval. It stops for the
 * extension's own writes, {@code Approvals} children, translations, pages a move, rename or restore job brings to
 * their reference, a page renamed without a job (recognized by {@link JoblessRenames}), and a page a recycle-bin
 * restore is saving (between its {@code DocumentRestoringEvent} and {@code DocumentRestoredEvent}, on the same
 * thread): none of these is a creation. A page a copy job that copies
 * children creates waits for that job to finish, since its records may come after it.
 *
 * @version $Id$
 */
@Component
@Named(WorkflowEntryListener.NAME)
@Singleton
public class WorkflowEntryListener extends AbstractEventListener
{
    /**
     * The listener's name.
     */
    public static final String NAME = "org.xwiki.contrib.pageapproval.internal.listener.WorkflowEntryListener";

    private static final String RESTORING = "approval.restoring";

    private static final String APPROVALS = "Approvals";

    @Inject
    private CreatedPages createdPages;

    @Inject
    private ApprovalWriteMarker writeMarker;

    @Inject
    @Named(JoblessRenames.NAME)
    private JoblessRenames joblessRenames;

    @Inject
    private JobContext jobContext;

    @Inject
    private Execution execution;

    @Inject
    private Logger logger;

    /**
     * The pages created by a copy job that copies children, entered once it finishes, by job id.
     */
    private final Map<List<String>, Set<DocumentReference>> deferred = new ConcurrentHashMap<>();

    /**
     * Listens to page creations, recycle-bin restores and the end of jobs.
     */
    public WorkflowEntryListener()
    {
        super(NAME, new DocumentCreatedEvent(), new DocumentRestoringEvent(), new DocumentRestoredEvent(),
            new JobFinishedEvent());
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        if (event instanceof JobFinishedEvent) {
            // Jobs with no id, such as Extension Manager's, defer nothing; the map takes no null key.
            List<String> jobId = ((JobFinishedEvent) event).getJobId();
            Set<DocumentReference> pages = jobId == null ? null : this.deferred.remove(jobId);
            if (pages != null) {
                pages.forEach(this::copied);
            }
        } else if (event instanceof DocumentRestoringEvent) {
            // A cancelled restore saves nothing, so it must not hide a later creation at that reference.
            if (!((DocumentRestoringEvent) event).isCanceled()) {
                restoring(((XWikiDocument) source).getDocumentReference(), true);
            }
        } else if (event instanceof DocumentRestoredEvent) {
            restoring(((XWikiDocument) source).getDocumentReference(), false);
        } else {
            created((XWikiDocument) source);
        }
    }

    private void created(XWikiDocument page)
    {
        DocumentReference reference = page.getDocumentReference();
        if (isNotACreation(page)) {
            return;
        }
        Job job = this.jobContext.getCurrentJob();
        Request request = job == null ? null : job.getRequest();
        if (request instanceof MoveRequest || request instanceof RestoreRequest) {
            // A move or rename is not a creation; the move listener carries the records.
            return;
        }
        if (request instanceof CopyRequest && copiesChildren((CopyRequest) request) && request.getId() != null) {
            this.deferred.computeIfAbsent(request.getId(), id -> ConcurrentHashMap.newKeySet()).add(reference);
            return;
        }
        try {
            this.createdPages.created(page);
        } catch (Exception e) {
            this.logger.error("Failed to put [{}] in the approval workflow.", reference, e);
        }
    }

    private boolean isNotACreation(XWikiDocument page)
    {
        if (this.writeMarker.isWriting() || !Locale.ROOT.equals(page.getLocale())) {
            return true;
        }
        DocumentReference reference = page.getDocumentReference();
        return APPROVALS.equals(reference.getName()) || isRestoring(reference)
            || this.joblessRenames.renamedFrom(page) != null;
    }

    private void copied(DocumentReference reference)
    {
        try {
            this.createdPages.copied(reference);
        } catch (Exception e) {
            this.logger.error("Failed to settle the approval records of the copy [{}].", reference, e);
        }
    }

    private static boolean copiesChildren(CopyRequest request)
    {
        return request.isDeep() || request.getEntityReferences().stream()
            .anyMatch(source -> source.getType() == EntityType.SPACE || source.getType() == EntityType.WIKI);
    }

    @SuppressWarnings("unchecked")
    private void restoring(DocumentReference reference, boolean started)
    {
        ExecutionContext context = this.execution.getContext();
        if (context != null) {
            Set<DocumentReference> pages = (Set<DocumentReference>) context.getProperty(RESTORING);
            if (pages == null) {
                pages = new HashSet<>();
                context.setProperty(RESTORING, pages);
            }
            if (started) {
                pages.add(reference);
            } else {
                pages.remove(reference);
            }
        }
    }

    /**
     * @return whether a restore is saving the page; the flag is consumed, so a restore whose save failed before its
     *     creation event cannot hide a later creation at that reference
     */
    @SuppressWarnings("unchecked")
    private boolean isRestoring(DocumentReference reference)
    {
        ExecutionContext context = this.execution.getContext();
        Set<DocumentReference> pages = context == null ? null : (Set<DocumentReference>) context.getProperty(RESTORING);
        return pages != null && pages.remove(reference);
    }
}
