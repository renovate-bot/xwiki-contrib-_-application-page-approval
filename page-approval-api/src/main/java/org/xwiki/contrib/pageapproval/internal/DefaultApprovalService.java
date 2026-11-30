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

import java.util.ArrayList;
import java.util.List;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.contrib.pageapproval.ApprovalService;
import org.xwiki.contrib.pageapproval.ApprovalStatus;
import org.xwiki.contrib.pageapproval.PageArchive;
import org.xwiki.contrib.pageapproval.VersionApproval;
import org.xwiki.contrib.pageapproval.VersionStatus;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.security.authorization.ContextualAuthorizationManager;
import org.xwiki.security.authorization.Right;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * The approval service. Reads derive the page's state from its history and records through
 * {@link ApprovalStateCalculator}, and return nothing for a page the current user cannot view; writes are
 * {@link ApprovalActions}'.
 *
 * @version $Id$
 */
@Component
@Singleton
public class DefaultApprovalService implements ApprovalService
{
    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private ContextualAuthorizationManager authorization;

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private VersionHistory versionHistory;

    @Inject
    @Named("current")
    private DocumentReferenceResolver<String> referenceResolver;

    @Inject
    private ApprovalActions actions;

    @Inject
    private Logger logger;

    @Override
    public boolean isUnderApproval(DocumentReference docRef)
    {
        Loaded loaded = load(docRef);
        return loaded != null && loaded.state.isUnderApproval();
    }

    @Override
    public ApprovalStatus getVersionStatus(DocumentReference docRef, String version)
    {
        Loaded loaded = load(docRef);
        return loaded == null ? null : loaded.state.getStatus(version);
    }

    @Override
    public List<VersionStatus> getVersionStatuses(DocumentReference docRef)
    {
        Loaded loaded = load(docRef);
        List<VersionStatus> statuses = new ArrayList<>();
        if (loaded != null) {
            for (int index = 0; index < loaded.history.size(); index++) {
                VersionInfo version = loaded.history.get(index);
                ApprovalStatus status = loaded.state.getStatus(version.getNumber());
                if (status != null) {
                    ApprovalEvent decision = loaded.state.getDecidingEvent(version.getNumber());
                    ApprovalState.Range approval = loaded.state.getCoveringApproval(version.getNumber());
                    statuses.add(new VersionStatus(version.getNumber(), version.getDate(), status,
                        decision == null ? null : decision.getUser(), decision == null ? null : decision.getDate(),
                        approval == null ? null : approval.getApprovedVersion(),
                        supersedingVersion(loaded.history, index, decision)));
                }
            }
        }
        return statuses;
    }

    /**
     * The version whose submission withdrew this one, when the event deciding its status is that withdrawal: a reject
     * event commented as one and naming a later version of the history. A comment naming no later
     * version is an approver's own wording, and the version stays rejected.
     */
    private static String supersedingVersion(List<VersionInfo> history, int index, ApprovalEvent decision)
    {
        String superseding = decision == null ? null : decision.getSupersedingVersion();
        if (superseding != null) {
            for (int later = index + 1; later < history.size(); later++) {
                if (history.get(later).getNumber().equals(superseding)) {
                    return superseding;
                }
            }
        }
        return null;
    }

    @Override
    public VersionApproval getApproval(DocumentReference docRef, String version)
    {
        Loaded loaded = load(docRef);
        ApprovalState.Range range = loaded == null ? null : loaded.state.getCoveringApproval(version);
        if (range == null) {
            return null;
        }
        ApprovalEvent event = range.getEvent();
        return new VersionApproval(range.getApprovedVersion(), range.getToVersion(), event.getUser(), event.getDate(),
            event.getComment());
    }

    @Override
    public String getLatestApprovedVersion(DocumentReference docRef)
    {
        Loaded loaded = load(docRef);
        return loaded == null ? null : loaded.state.getLatestApprovedVersion();
    }

    @Override
    public String getDefaultVersion(DocumentReference docRef)
    {
        Loaded loaded = load(docRef);
        return loaded == null ? null : loaded.state.getDefaultVersion();
    }

    @Override
    public boolean isApprover(DocumentReference docRef)
    {
        Loaded loaded = load(docRef);
        DocumentReference child = ApprovalReferences.child(ApprovalReferences.withoutLocale(docRef));
        return loaded != null && loaded.state.isUnderApproval() && child != null
            && this.authorization.hasAccess(Right.EDIT, child);
    }

    @Override
    public List<DocumentReference> getApproversGroups(DocumentReference docRef)
    {
        Loaded loaded = load(docRef);
        List<DocumentReference> approvers = new ArrayList<>();
        if (loaded != null && loaded.state.isUnderApproval()) {
            DocumentReference child = ApprovalReferences.child(ApprovalReferences.withoutLocale(docRef));
            for (Records.Rule rule : loaded.records.getRules()) {
                if (rule.isEditAllowNamingSomeone()) {
                    rule.getGroups().forEach(group -> approvers.add(this.referenceResolver.resolve(group, child)));
                    rule.getUsers().forEach(user -> approvers.add(this.referenceResolver.resolve(user, child)));
                }
            }
        }
        return approvers;
    }

    @Override
    public PageArchive getArchive(DocumentReference docRef)
    {
        Loaded loaded = load(docRef);
        ApprovalEvent archive = loaded == null ? null : loaded.state.getArchiveEvent();
        return archive == null ? null : new PageArchive(archive.getDate(), archive.getUser(), archive.getComment());
    }

    @Override
    public void submitForApproval(DocumentReference docRef, String version, String comments)
    {
        this.actions.submit(docRef, version, comments);
    }

    @Override
    public void approveVersion(DocumentReference docRef, String version, String comments)
    {
        this.actions.approve(docRef, version, comments);
    }

    @Override
    public void rejectVersion(DocumentReference docRef, String version, String comments)
    {
        this.actions.reject(docRef, version, comments);
    }

    @Override
    public void archive(DocumentReference docRef, String comments)
    {
        this.actions.archive(docRef, comments);
    }

    @Override
    public void restore(DocumentReference docRef, String comments)
    {
        this.actions.restore(docRef, comments);
    }

    /**
     * @return the page with its history, records and state, or {@code null} when the current user cannot view it, it
     *     does not exist, or it cannot be read (logged)
     */
    private Loaded load(DocumentReference docRef)
    {
        // The default-locale document: a reference naming a translation would read the translation's history.
        DocumentReference page = ApprovalReferences.withoutLocale(docRef);
        if (page == null || !this.authorization.hasAccess(Right.VIEW, page)) {
            return null;
        }
        XWikiContext xcontext = this.contextProvider.get();
        try {
            XWikiDocument document = xcontext.getWiki().getDocument(page, xcontext);
            if (document.isNew()) {
                return null;
            }
            Records records = this.approvalRecords.load(page);
            // With no Approvals child the page is not under approval whatever its history, so the archive is not
            // read: the status indicator asks on every view of every page, and the state then depends only on the
            // current version.
            List<VersionInfo> history = records.exists() ? this.versionHistory.get(document)
                : List.of(new VersionInfo(document.getVersion(), document.getDate()));
            return new Loaded(history, records, ApprovalStateCalculator.compute(history, records.getEvents()));
        } catch (XWikiException e) {
            this.logger.error("Failed to read the approval state of [{}].", page, e);
            return null;
        }
    }

    /**
     * A page's history, records and derived state, read once per call.
     */
    private static final class Loaded
    {
        private final List<VersionInfo> history;

        private final Records records;

        private final ApprovalState state;

        Loaded(List<VersionInfo> history, Records records, ApprovalState state)
        {
            this.history = history;
            this.records = records;
            this.state = state;
        }
    }
}
