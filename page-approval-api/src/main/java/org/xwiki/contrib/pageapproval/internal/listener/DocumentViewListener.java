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

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalReferences;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.bridge.event.ActionExecutingEvent;
import org.xwiki.component.annotation.Component;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.CancelableEvent;
import org.xwiki.observation.event.Event;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.web.XWikiRequest;

/**
 * Shows the latest covered version when a page under approval is viewed without naming a version: a
 * plain view whose default version is not the current one is redirected to the same URL with {@code rev}
 * added, which XWiki renders as an older revision in restricted mode. A page with no approved version is not
 * redirected: its read restriction already decides who sees its current version. The default view chooses what is
 * displayed, not who may read.
 *
 * @version $Id$
 */
@Component
@Named(DocumentViewListener.NAME)
@Singleton
public class DocumentViewListener extends AbstractEventListener
{
    /**
     * The listener's name.
     */
    public static final String NAME = "org.xwiki.contrib.pageapproval.internal.listener.DocumentViewListener";

    /**
     * Request parameters that name what to display: a request carrying one is not a plain page view, and the redirect
     * itself carries {@code rev}, so it never loops.
     */
    private static final List<String> DISPLAY_PARAMETERS = List.of("rev", "xpage", "viewer", "sheet");

    private static final String VIEW = "view";

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private PageStates pageStates;

    @Inject
    private Logger logger;

    /**
     * Listens to the view action, before it runs.
     */
    public DocumentViewListener()
    {
        super(NAME, new ActionExecutingEvent(VIEW));
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        XWikiContext xcontext = (XWikiContext) data;
        XWikiDocument page = xcontext.getDoc();
        if (!isPlainView(xcontext, page)) {
            return;
        }
        try {
            String defaultVersion = versionToShow(page);
            if (defaultVersion == null) {
                return;
            }
            String query = StringUtils.defaultString(xcontext.getRequest().getQueryString());
            String url = page.getURL(VIEW, (query.isEmpty() ? "" : query + '&') + "rev=" + defaultVersion, xcontext);
            xcontext.getResponse().sendRedirect(url);
            // A cancelled action returns without rendering.
            ((CancelableEvent) event).cancel();
        } catch (Exception e) {
            this.logger.warn("Failed to redirect [{}] to its default version; the current version is shown.",
                page.getDocumentReference(), e);
        }
    }

    private static boolean isPlainView(XWikiContext xcontext, XWikiDocument page)
    {
        boolean viewsAPage = VIEW.equals(xcontext.getAction()) && page != null && !page.isNew();
        return viewsAPage && xcontext.getRequest() != null
            && ApprovalReferences.child(page.getDocumentReference()) != null
            && !namesWhatToDisplay(xcontext.getRequest());
    }

    /**
     * @return the latest covered version when the page should be shown at it, or {@code null} when the page is
     *     displayed as usual: not under approval, never approved, or covered up to its current version
     */
    private String versionToShow(XWikiDocument page) throws Exception
    {
        Records records = this.approvalRecords.load(page.getDocumentReference());
        if (!records.exists()) {
            return null;
        }
        ApprovalState state = ApprovalStateCalculator.compute(this.pageStates.history(page), records.getEvents());
        String defaultVersion = state.getDefaultVersion();
        boolean showsAnother = state.isUnderApproval() && state.getLatestApprovedVersion() != null
            && !defaultVersion.equals(page.getVersion());
        return showsAnother ? defaultVersion : null;
    }

    private static boolean namesWhatToDisplay(XWikiRequest request)
    {
        for (String parameter : DISPLAY_PARAMETERS) {
            if (request.getParameter(parameter) != null) {
                return true;
            }
        }
        return false;
    }
}
