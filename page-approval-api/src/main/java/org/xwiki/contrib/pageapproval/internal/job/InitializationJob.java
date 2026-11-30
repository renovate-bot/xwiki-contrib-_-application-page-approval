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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;

import org.xwiki.contrib.pageapproval.internal.ApprovalConfiguration;
import org.xwiki.contrib.pageapproval.internal.ApprovalEntry;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalReferences;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.VersionHistory;
import org.xwiki.component.annotation.Component;
import org.xwiki.job.AbstractJob;
import org.xwiki.job.Job;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.EntityReferenceSerializer;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.query.Query;
import org.xwiki.query.QueryException;
import org.xwiki.query.QueryManager;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;

/**
 * Enters a wiki's existing pages carrying an object of a workflow class, each approved as is. It skips
 * pages already under approval; it enters only pages carrying a class added to the list since its last complete run,
 * and lists the others it finds not under approval, as it lists terminal pages, without entering them. The class list
 * is recorded on {@code XWiki.PageApproval.InitializationJob} only once a run completes, so a run that fails is redone;
 * with it go the pages whose entry failed, which the next run enters as if their class had just been added, so a page
 * that failed once is not left out of the workflow for good.
 *
 * @version $Id$
 */
@Component
@Named(InitializationJob.JOB_TYPE)
public class InitializationJob extends AbstractJob<InitializationRequest, InitializationStatus>
{
    /**
     * The job type.
     */
    public static final String JOB_TYPE = "approval/initialization";

    private static final String INITIALIZED_CLASSES = "initializedClasses";

    private static final String RETRY_PAGES = "retryPages";

    private static final String PAGES_QUERY = "select distinct doc.fullName, obj.className from XWikiDocument doc, "
        + "BaseObject obj where obj.name = doc.fullName and obj.className in (:classes) and doc.translation = 0 "
        + "order by doc.fullName";

    @Inject
    private ApprovalConfiguration configuration;

    @Inject
    private ApprovalEntry approvalEntry;

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private VersionHistory versionHistory;

    @Inject
    private QueryManager queryManager;

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    @Named("local")
    private EntityReferenceSerializer<String> localSerializer;

    @Inject
    @Named("current")
    private DocumentReferenceResolver<String> referenceResolver;

    @Override
    public String getType()
    {
        return JOB_TYPE;
    }

    @Override
    protected InitializationStatus createNewStatus(InitializationRequest request)
    {
        Job currentJob = this.jobContext.getCurrentJob();
        return new InitializationStatus(JOB_TYPE, request, currentJob == null ? null : currentJob.getStatus(),
            this.observationManager, this.loggerManager);
    }

    @Override
    protected void runInternal() throws Exception
    {
        XWikiContext xcontext = this.contextProvider.get();
        WikiReference wiki = xcontext.getWikiReference();
        Set<DocumentReference> listed = this.configuration.getWorkflowClasses();
        Set<String> classes = listed.stream().map(this.localSerializer::serialize)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        BaseObject record = record(xcontext, wiki);
        Set<String> recorded = recorded(record, INITIALIZED_CLASSES);
        Set<String> retry = recorded(record, RETRY_PAGES);
        Set<String> added = classes.stream().filter(type -> !recorded.contains(type)).collect(Collectors.toSet());
        List<String> failed = new ArrayList<>();
        Map<String, Set<String>> pages = classes.isEmpty() ? Map.of() : carriedClasses(classes, wiki);
        this.progressManager.pushLevelProgress(pages.size(), this);
        try {
            for (Map.Entry<String, Set<String>> entry : pages.entrySet()) {
                this.progressManager.startStep(this);
                DocumentReference reference = this.referenceResolver.resolve(entry.getKey(), wiki);
                // Decided before anything that can fail on this page, so that only a page the job means to enter is
                // retried when it fails: retrying any other would approve as is a page the job must only report.
                boolean enterable = ApprovalReferences.child(reference) != null
                    && (retry.contains(entry.getKey()) || entry.getValue().stream().anyMatch(added::contains));
                if (!process(reference, enterable, xcontext)) {
                    failed.add(entry.getKey());
                }
                this.progressManager.endStep(this);
            }
        } finally {
            this.progressManager.popLevelProgress(this);
        }
        record(classes, failed, xcontext, wiki);
    }

    /**
     * @return each page carrying an object of a listed class, in name order, with the listed classes it carries
     */
    private Map<String, Set<String>> carriedClasses(Set<String> classes, WikiReference wiki) throws QueryException
    {
        Map<String, Set<String>> pages = new LinkedHashMap<>();
        List<Object[]> rows = this.queryManager.createQuery(PAGES_QUERY, Query.HQL)
            .bindValue("classes", List.copyOf(classes)).setWiki(wiki.getName()).execute();
        for (Object[] row : rows) {
            pages.computeIfAbsent((String) row[0], name -> new LinkedHashSet<>()).add((String) row[1]);
        }
        return pages;
    }

    /**
     * @param enterable whether the job means to enter the page: non-terminal, and carrying a class added since the
     *     last complete run or retried after its entry failed
     * @return {@code false} when the entry of an enterable page failed, which the next run retries
     */
    private boolean process(DocumentReference reference, boolean enterable, XWikiContext xcontext)
    {
        try {
            XWikiDocument page = xcontext.getWiki().getDocument(reference, xcontext);
            if (ApprovalStateCalculator.compute(this.versionHistory.get(page),
                this.approvalRecords.load(reference).getEvents()).isUnderApproval()) {
                this.status.skipped(reference);
            } else if (!enterable) {
                // Terminal, or not under approval for another reason: entering it would publish unreviewed content.
                this.status.reported(reference);
            } else if (this.approvalEntry.enter(page, true)) {
                this.status.entered(reference);
            } else {
                this.status.skipped(reference);
            }
            return true;
        } catch (Exception e) {
            this.status.reported(reference);
            if (enterable) {
                this.logger.error("Failed to enter [{}] in the approval workflow; the next run retries it.",
                    reference, e);
                return false;
            }
            this.logger.error("Failed to read the approval state of [{}]; it is reported.", reference, e);
            return true;
        }
    }

    private BaseObject record(XWikiContext xcontext, WikiReference wiki) throws Exception
    {
        return xcontext.getWiki()
            .getDocument(new DocumentReference(ApprovalReferences.INITIALIZATION_JOB_PAGE, wiki), xcontext)
            .getXObject(ApprovalReferences.INITIALIZATION_JOB_CLASS);
    }

    private static Set<String> recorded(BaseObject record, String property)
    {
        return record == null ? Set.of() : new LinkedHashSet<String>(record.getListValue(property));
    }

    private void record(Set<String> classes, List<String> failed, XWikiContext xcontext, WikiReference wiki)
        throws Exception
    {
        XWikiDocument page = xcontext.getWiki()
            .getDocument(new DocumentReference(ApprovalReferences.INITIALIZATION_JOB_PAGE, wiki), xcontext).clone();
        BaseObject record = page.getXObject(ApprovalReferences.INITIALIZATION_JOB_CLASS, true, xcontext);
        // Through the class, so each list is stored as the class declares it.
        record.set(INITIALIZED_CLASSES, List.copyOf(classes), xcontext);
        record.set(RETRY_PAGES, failed, xcontext);
        // An existing record page keeps its effective metadata author, as the records do.
        ApprovalRecords.setAuthor(page, xcontext.getUserReference());
        xcontext.getWiki().saveDocument(page, "Initialization job run", xcontext);
    }
}
