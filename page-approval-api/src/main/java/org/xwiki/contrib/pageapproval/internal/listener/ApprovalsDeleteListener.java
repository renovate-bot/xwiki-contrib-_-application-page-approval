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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalReferences;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.PageMover;
import org.xwiki.contrib.pageapproval.internal.ReadRestriction;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.WriteMode;
import org.xwiki.bridge.event.DocumentDeletingEvent;
import org.xwiki.component.annotation.Component;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.job.Request;
import org.xwiki.job.event.JobFinishedEvent;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.Event;
import org.xwiki.refactoring.job.DeleteRequest;

import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Deletes a page's approval records with it when a delete job deletes it: once the job has finished,
 * the read restriction the records' summary names is removed from the page's {@code WebPreferences}, and its
 * {@code Approvals} child goes to the recycle bin, both with the service's own rights. Restoring the page alone then
 * leaves it out of the workflow, an accepted limitation; restoring the child too brings it back.
 *
 * @version $Id$
 */
@Component
@Named(ApprovalsDeleteListener.NAME)
@Singleton
public class ApprovalsDeleteListener extends AbstractEventListener
{
    /**
     * The listener's name.
     */
    public static final String NAME = "org.xwiki.contrib.pageapproval.internal.listener.ApprovalsDeleteListener";

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private PageStates pageStates;

    @Inject
    private PageMover pageMover;

    @Inject
    private ReadRestriction readRestriction;

    @Inject
    private ApprovalWriteMarker writeMarker;

    @Inject
    private JobContext jobContext;

    @Inject
    private Logger logger;

    /**
     * The pages under approval each running delete job deleted, by job id.
     */
    private final Map<List<String>, Set<DocumentReference>> pending = new ConcurrentHashMap<>();

    /**
     * Listens to page deletions and to the end of jobs.
     */
    public ApprovalsDeleteListener()
    {
        super(NAME, new DocumentDeletingEvent(), new JobFinishedEvent());
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        if (event instanceof JobFinishedEvent) {
            settle(((JobFinishedEvent) event).getJobId());
        } else if (!this.writeMarker.isWriting()) {
            XWikiDocument blank = (XWikiDocument) source;
            deleting(blank.getOriginalDocument() == null ? blank : blank.getOriginalDocument());
        }
    }

    /**
     * Notes a page under approval a delete job is deleting. Whether it is under approval is decided now, while its
     * history is still there to match its records against.
     */
    private void deleting(XWikiDocument page)
    {
        Job job = this.jobContext.getCurrentJob();
        Request request = job == null ? null : job.getRequest();
        // A delete job's deletions only. A move job, and a rename made without one, delete their source page too, and
        // the target needs the records left in place to carry them. A job no finished event will name
        // cannot be waited for, so its pages keep their records too. Translations and terminal pages have none.
        if (!(request instanceof DeleteRequest) || request.getId() == null || !Locale.ROOT.equals(page.getLocale())
            || ApprovalReferences.child(page.getDocumentReference()) == null) {
            return;
        }
        DocumentReference reference = page.getDocumentReference();
        try {
            ApprovalState state = this.pageStates.state(reference);
            if (state != null && state.isUnderApproval()) {
                this.pending.computeIfAbsent(request.getId(), id -> ConcurrentHashMap.newKeySet()).add(reference);
            }
        } catch (Exception e) {
            this.logger.error("Failed to read the approval state of [{}], whose records stay after its deletion.",
                reference, e);
        }
    }

    private void settle(List<String> jobId)
    {
        Set<DocumentReference> pages = jobId == null ? null : this.pending.remove(jobId);
        if (pages != null) {
            pages.forEach(this::deleteRecords);
        }
    }

    /**
     * Deletes a deleted page's records, unless the page exists again (a listener cancelled its deletion, or a page
     * was created there since, whose entry took the records over), or the job already deleted them with the page's
     * children.
     */
    private void deleteRecords(DocumentReference page)
    {
        try {
            if (this.pageStates.page(page) != null) {
                return;
            }
            this.approvalRecords.withLock(page, WriteMode.REPORT, () -> {
                Records records = this.approvalRecords.load(page);
                if (records.exists()) {
                    // Removed while the summary still names it: a page created here later finds a leftover
                    // restriction only through that summary, and the summary goes with the child.
                    this.readRestriction.remove(page, records.getSummary().getRestriction());
                    this.pageMover.delete(ApprovalReferences.child(page));
                }
                return null;
            });
        } catch (Exception e) {
            this.logger.error("Failed to delete the approval records of the deleted page [{}].", page, e);
        }
    }
}
