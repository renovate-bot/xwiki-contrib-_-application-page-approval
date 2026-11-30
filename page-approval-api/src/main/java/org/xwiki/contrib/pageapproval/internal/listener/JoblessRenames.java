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
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.xwiki.bridge.event.DocumentDeletedEvent;
import org.xwiki.component.annotation.Component;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.EventListener;
import org.xwiki.observation.event.Event;
import org.xwiki.refactoring.job.MoveRequest;

import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Recognizes a rename made without a move job: {@code XWiki.renameDocument}, which the
 * deprecated script API calls, notifies no rename event, only the source page's deletion followed, on the same
 * thread, by the target page's creation with the same version and date. A move job's renames are left to its
 * rename events. It records deletions itself, as a listener, so the listeners that consult it depend on no other.
 *
 * @version $Id$
 */
@Component(roles = {JoblessRenames.class, EventListener.class})
@Named(JoblessRenames.NAME)
@Singleton
public class JoblessRenames extends AbstractEventListener
{
    /**
     * The component's name, under both its roles.
     */
    public static final String NAME = "org.xwiki.contrib.pageapproval.internal.listener.JoblessRenames";

    private static final String DELETED = "approval.deleted";

    @Inject
    private Execution execution;

    @Inject
    private JobContext jobContext;

    /**
     * Listens to page deletions.
     */
    public JoblessRenames()
    {
        super(NAME, new DocumentDeletedEvent());
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        deleted((XWikiDocument) source);
    }

    /**
     * Remembers a deleted page for the rest of the request, so a creation that follows can be matched to it.
     *
     * @param blank the source of the deletion event, whose original document is the deleted page
     */
    @SuppressWarnings("unchecked")
    public void deleted(XWikiDocument blank)
    {
        XWikiDocument page = blank.getOriginalDocument() == null ? blank : blank.getOriginalDocument();
        ExecutionContext context = this.execution.getContext();
        if (context != null && Locale.ROOT.equals(page.getLocale()) && page.getDate() != null) {
            List<Deleted> deleted = (List<Deleted>) context.getProperty(DELETED);
            if (deleted == null) {
                deleted = new ArrayList<>();
                context.setProperty(DELETED, deleted);
            }
            deleted.add(new Deleted(page.getDocumentReference(), page.getVersion(), page.getDate()));
        }
    }

    /**
     * @param created a created page
     * @return the page it was renamed from without a move job, the latest such deletion in this request; {@code null}
     *     when it is a creation, or a move job's rename
     */
    @SuppressWarnings("unchecked")
    public DocumentReference renamedFrom(XWikiDocument created)
    {
        Job job = this.jobContext.getCurrentJob();
        ExecutionContext context = this.execution.getContext();
        List<Deleted> deleted = context == null ? null : (List<Deleted>) context.getProperty(DELETED);
        if (deleted == null || job != null && job.getRequest() instanceof MoveRequest || created.getDate() == null) {
            return null;
        }
        for (int i = deleted.size() - 1; i >= 0; i--) {
            Deleted page = deleted.get(i);
            if (!page.reference.equals(created.getDocumentReference())
                && Objects.equals(page.version, created.getVersion()) && page.date == created.getDate().getTime()) {
                return page.reference;
            }
        }
        return null;
    }

    private static final class Deleted
    {
        private final DocumentReference reference;

        private final String version;

        private final long date;

        Deleted(DocumentReference reference, String version, Date date)
        {
            this.reference = reference;
            this.version = version;
            this.date = date.getTime();
        }
    }
}
