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

import org.slf4j.Logger;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.ReadRestriction;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.RecordsMapper;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.contrib.pageapproval.internal.WriteMode;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Follows an accepted hand save of the {@code Approvals} child of a page under approval: the
 * summary is rewritten from the events, and the read restriction is present exactly
 * when the page has no approved version, rewritten from the child's edit rule when that rule changed. The restriction's
 * number is taken from the summary as stored before the hand save, so a hand edit of the summary cannot point the
 * extension at another rule.
 *
 * @version $Id$
 */
@Component(roles = ApprovalsResync.class)
@Singleton
public class ApprovalsResync
{
    @Inject
    private RecordsMapper mapper;

    @Inject
    private PageStates pageStates;

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private ReadRestriction readRestriction;

    @Inject
    private AuthorizationManager authorizationManager;

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private Logger logger;

    private static boolean changed(Records before, Records after)
    {
        return !before.getRules().equals(after.getRules()) || !before.getEvents().equals(after.getEvents())
            || !before.getSummary().equals(after.getSummary());
    }

    /**
     * Brings the read restriction in line with the edited records and returns the restriction the summary names
     * afterwards; the one stored before the hand save is the only one acted on.
     */
    private Records.Restriction restrictionAfter(DocumentReference page, XWikiDocument pageDocument,
        ApprovalState state, Records before, Records after) throws Exception
    {
        Records.Restriction stored = before.getSummary().getRestriction();
        Records.Restriction restriction = stored;
        if (state.getLatestApprovedVersion() != null) {
            restriction = this.readRestriction.remove(page, stored);
        } else if ((stored == null || !before.getRules().equals(after.getRules())) && savedByASpaceAdmin(page)) {
            // Only after an admin's edit: the restriction is a view allow in WebPreferences, which outranks rules set
            // higher up, so an approver who could rewrite it from the edit rule they may change would open the page to
            // anyone they name. Written before the summary names it, so a failure leaves the page
            // restricted.
            restriction =
                this.readRestriction.write(page, pageDocument.getCreatorReference(), after.getRules(), stored);
        }
        return restriction;
    }

    /**
     * @return whether the user whose hand save is being followed may edit the rights of the page's space, which the
     *     restriction lives in
     */
    private boolean savedByASpaceAdmin(DocumentReference page)
    {
        return this.authorizationManager.hasAccess(Right.ADMIN, this.contextProvider.get().getUserReference(),
            page.getLastSpaceReference());
    }

    /**
     * @param child the child, as just saved by hand
     */
    public void afterHandSave(XWikiDocument child)
    {
        DocumentReference page = PageStates.parentOf(child.getDocumentReference());
        try {
            XWikiDocument pageDocument = this.pageStates.page(page);
            if (pageDocument == null) {
                return;
            }
            Records after = this.mapper.read(child);
            XWikiDocument original = child.getOriginalDocument();
            Records before = original == null || original.isNew() ? Records.none() : this.mapper.read(original);
            List<VersionInfo> history = this.pageStates.history(pageDocument);
            ApprovalState state = ApprovalStateCalculator.compute(history, after.getEvents());
            if (!state.isUnderApproval() || !changed(before, after)) {
                return;
            }
            Records.Restriction restriction = restrictionAfter(page, pageDocument, state, before, after);
            this.approvalRecords.update(page,
                current -> current.withSummary(current.getSummary().withRestriction(restriction)), WriteMode.REPORT,
                "Followed a hand edit of the approval records");
        } catch (Exception e) {
            this.logger.error("Failed to follow the hand edit of the approval records of [{}].", page, e);
        }
    }
}
