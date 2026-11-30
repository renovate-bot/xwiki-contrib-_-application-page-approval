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
import javax.inject.Provider;
import javax.inject.Singleton;

import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.VersionHistory;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Reads pages and their approval state for the listeners, which see a page from one of its events rather than through
 * the service, whose reads are filtered by the current user's view right.
 *
 * @version $Id$
 */
@Component(roles = PageStates.class)
@Singleton
public class PageStates
{
    private static final String HOME_PAGE = "WebHome";

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private VersionHistory versionHistory;

    @Inject
    private ApprovalRecords approvalRecords;

    /**
     * @param child an {@code Approvals} child
     * @return the page whose records it holds
     */
    public static DocumentReference parentOf(DocumentReference child)
    {
        return new DocumentReference(HOME_PAGE, child.getLastSpaceReference());
    }

    /**
     * @param reference a page
     * @return the page, or {@code null} when it does not exist
     * @throws XWikiException when it cannot be read
     */
    public XWikiDocument page(DocumentReference reference) throws XWikiException
    {
        XWikiContext xcontext = this.contextProvider.get();
        XWikiDocument document = xcontext.getWiki().getDocument(reference, xcontext);
        return document.isNew() ? null : document;
    }

    /**
     * @param page an existing page
     * @return its history, oldest first
     * @throws XWikiException when the archive cannot be read
     */
    public List<VersionInfo> history(XWikiDocument page) throws XWikiException
    {
        return this.versionHistory.get(page);
    }

    /**
     * @param page a page
     * @return its state from its stored records, or {@code null} when it does not exist
     * @throws XWikiException when it cannot be read
     */
    public ApprovalState state(DocumentReference page) throws XWikiException
    {
        XWikiDocument document = page(page);
        return document == null ? null
            : ApprovalStateCalculator.compute(history(document), this.approvalRecords.load(page).getEvents());
    }

    /**
     * @param child an {@code Approvals} child being saved
     * @param before the child's records as stored before the save
     * @return the parent page's state as it stood before the save, or {@code null} when the parent does not exist
     * @throws XWikiException when the parent or its history cannot be read
     */
    public ApprovalState parentStateBefore(XWikiDocument child, Records before) throws XWikiException
    {
        XWikiDocument page = page(parentOf(child.getDocumentReference()));
        return page == null ? null : ApprovalStateCalculator.compute(history(page), before.getEvents());
    }
}
