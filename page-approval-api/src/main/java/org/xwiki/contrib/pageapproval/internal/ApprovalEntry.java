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
package org.xwiki.contrib.pageapproval.internal;

import java.util.Date;
import java.util.List;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.xwiki.contrib.pageapproval.ApprovalException;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReferenceSerializer;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Puts a page in the workflow, for the entry listener and for the initialization
 * job, which approves the page as is. The approvers group is computed before the child's lock is taken, since a
 * resolver may run for seconds; everything after runs under it, starting with a re-check that the page is not under
 * approval, so the listener, a deferred copy entry and the job, or two job runs, never enter one page twice.
 *
 * @version $Id$
 */
@Component(roles = ApprovalEntry.class)
@Singleton
public class ApprovalEntry
{
    private static final String AS_IS_COMMENT = "Approved as is by the initialization job";

    @Inject
    private ApproversComputer approversComputer;

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private ReadRestriction readRestriction;

    @Inject
    private VersionHistory versionHistory;

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    @Named("compactwiki")
    private EntityReferenceSerializer<String> compactSerializer;

    /**
     * @param page a non-terminal page carrying an object of a workflow class, as saved
     * @param approveAsIs whether its current version is recorded as approved, with no read restriction, as the
     *     initialization job does; otherwise the page starts as a draft, restricted
     * @return {@code true} when the page entered, {@code false} when it was already under approval and nothing was
     *     written
     * @throws ApprovalException when the records or the read restriction cannot be written; a restriction written
     *     before a failed records update stays, so the page is never left readable by mistake
     */
    public boolean enter(XWikiDocument page, boolean approveAsIs) throws ApprovalException
    {
        DocumentReference reference = ApprovalReferences.withoutLocale(page.getDocumentReference());
        DocumentReference child = ApprovalReferences.child(reference);
        if (child == null) {
            throw new IllegalArgumentException(String.format("[%s] is terminal and cannot enter the workflow",
                reference));
        }
        DocumentReference group = this.approversComputer.compute(page).orElseGet(
            () -> new DocumentReference(ApprovalReferences.NO_APPROVERS_GROUP, reference.getWikiReference()));
        List<Records.Rule> rules = rules(group, child);
        DocumentReference user = this.contextProvider.get().getUserReference();
        Date now = new Date();
        return this.approvalRecords.withLock(reference, WriteMode.REPORT, () -> {
            List<VersionInfo> history = this.versionHistory.get(page);
            Records stored = this.approvalRecords.load(reference);
            if (ApprovalStateCalculator.compute(history, stored.getEvents()).isUnderApproval()) {
                return false;
            }
            // Only a child the extension wrote names a rule to act on: a hand-made one could name an admin's rule.
            Records.Restriction leftover = this.approvalRecords.leftoverRestriction(reference, stored);
            Records.Restriction restriction;
            if (approveAsIs) {
                // A page the job enters is readable as it was: a leftover restriction goes, none is written.
                restriction = leftover == null ? null : this.readRestriction.remove(reference, leftover);
            } else {
                restriction = this.readRestriction.write(reference, page.getCreatorReference(), rules, leftover);
            }
            VersionInfo current = current(page, history);
            ApprovalEvent enter = ApprovalEvent.builder(ApprovalAction.ENTER)
                .version(current.getNumber(), current.getDate()).user(user).date(now).build();
            this.approvalRecords.update(reference, records -> {
                Records next = records.withRules(rules).withHidden(true).withEvent(enter);
                if (approveAsIs) {
                    next = next.withEvent(ApprovalEvent.builder(ApprovalAction.APPROVE)
                        .version(current.getNumber(), current.getDate()).toVersion(current.getNumber()).user(user)
                        .date(now).comment(AS_IS_COMMENT).build());
                }
                // Overwrites a leftover summary; its derived fields are recomputed from the events by the store.
                return next.withSummary(Records.Summary.EMPTY.withRestriction(restriction));
            }, WriteMode.REPORT, approveAsIs ? "Entered the workflow, approved as is" : "Entered the workflow");
            return true;
        });
    }

    /**
     * The child's page-level rules: edit granted to the approvers group, replacing any rule a
     * page that lived there left, and delete denied to everyone but admins, whom a
     * page-level rule cannot deny.
     */
    private List<Records.Rule> rules(DocumentReference group, DocumentReference child)
    {
        DocumentReference allUsers = new DocumentReference(ApprovalReferences.ALL_GROUP, child.getWikiReference());
        return List.of(
            new Records.Rule(List.of("edit"), List.of(this.compactSerializer.serialize(group, child)), List.of(),
                true),
            new Records.Rule(List.of("delete"), List.of(this.compactSerializer.serialize(allUsers, child)),
                List.of(), false));
    }

    private static VersionInfo current(XWikiDocument page, List<VersionInfo> history)
    {
        for (VersionInfo version : history) {
            if (version.getNumber().equals(page.getVersion())) {
                return version;
            }
        }
        return new VersionInfo(page.getVersion(), page.getDate());
    }
}
