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
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.contrib.pageapproval.internal.ApprovalConfiguration;
import org.xwiki.contrib.pageapproval.internal.ApprovalEntry;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalReferences;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.ReadRestriction;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.contrib.pageapproval.internal.WriteMode;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;

import com.xpn.xwiki.doc.XWikiDocument;

/**
 * What entry does with a created page once the entry listener has let it through, and
 * with a page a copy job that copies children created, once that job has finished.
 *
 * @version $Id$
 */
@Component(roles = CreatedPages.class)
@Singleton
public class CreatedPages
{
    @Inject
    private ApprovalEntry approvalEntry;

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private ReadRestriction readRestriction;

    @Inject
    private ApprovalConfiguration configuration;

    @Inject
    private PageStates pageStates;

    @Inject
    private Logger logger;

    /**
     * Enters a created page that carries an object of a workflow class, or removes the read restriction a page that
     * lived at its reference left when it carries none.
     *
     * @param page the created page, in its default locale
     * @throws Exception when the records, the restriction or the page's history cannot be read or written
     */
    public void created(XWikiDocument page) throws Exception
    {
        DocumentReference reference = ApprovalReferences.withoutLocale(page.getDocumentReference());
        Records records = this.approvalRecords.load(reference);
        // With no child, the page is not under approval whatever its history, which is then not read.
        if (records.exists() && state(page, records).isUnderApproval()) {
            return;
        }
        if (this.configuration.getWorkflowClasses().stream().noneMatch(type -> page.getXObject(type) != null)) {
            removeLeftoverRestriction(reference, records);
        } else if (ApprovalReferences.child(reference) == null) {
            this.logger.error("[{}] carries a workflow class but is terminal, so it cannot enter the approval "
                + "workflow; create it as a non-terminal page.", reference);
        } else {
            this.approvalEntry.enter(page, false);
        }
    }

    /**
     * Settles a page a copy job that copies children created, once the job has finished: a page whose records came
     * along gets its read restriction while it has no approved version, since a contributor's copy job cannot copy
     * a {@code WebPreferences} page; any other page is handled as a created one.
     *
     * @param reference the created page
     * @throws Exception when the records, the restriction or the page's history cannot be read or written
     */
    public void copied(DocumentReference reference) throws Exception
    {
        XWikiDocument page = this.pageStates.page(reference);
        if (page == null) {
            return;
        }
        if (!state(page, this.approvalRecords.load(reference)).isUnderApproval()) {
            // Entry re-checks under the child's lock.
            created(page);
            return;
        }
        // Under the lock, re-read: a first approval made since must not be followed by a restriction.
        this.approvalRecords.withLock(reference, WriteMode.REPORT, () -> {
            Records records = this.approvalRecords.load(reference);
            if (state(page, records).getLatestApprovedVersion() == null) {
                Records.Restriction restriction = this.readRestriction.write(reference, page.getCreatorReference(),
                    records.getRules(), records.getSummary().getRestriction());
                this.approvalRecords.update(reference,
                    current -> current.withSummary(current.getSummary().withRestriction(restriction)),
                    WriteMode.REPORT, "Wrote the read restriction of the copy");
            } else {
                // Nothing to change but the copied child's creator, the copier, who could otherwise delete it.
                this.approvalRecords.update(reference, current -> current, WriteMode.REPORT,
                    "Protected the copied records");
            }
            return null;
        });
    }

    private ApprovalState state(XWikiDocument page, Records records) throws Exception
    {
        List<VersionInfo> history = this.pageStates.history(page);
        return ApprovalStateCalculator.compute(history, records.getEvents());
    }

    private void removeLeftoverRestriction(DocumentReference reference, Records records) throws Exception
    {
        // Only a child the extension wrote names a rule to remove: a hand-made one could name an admin's rule.
        Records.Restriction leftover = this.approvalRecords.leftoverRestriction(reference, records);
        if (records.exists() && leftover != null) {
            Records.Restriction restriction = this.readRestriction.remove(reference, leftover);
            this.approvalRecords.update(reference,
                current -> current.withSummary(current.getSummary().withRestriction(restriction)), WriteMode.REPORT,
                "Removed the read restriction a deleted page left");
        }
    }
}
