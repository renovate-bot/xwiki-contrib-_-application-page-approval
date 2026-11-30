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
import java.util.List;
import java.util.Locale;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.contrib.pageapproval.internal.ApprovalConfiguration;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalReferences;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalStateCalculator;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.VersionHistory;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.contrib.pageapproval.internal.WhitelistComparator;
import org.xwiki.contrib.pageapproval.internal.WriteMode;
import org.xwiki.bridge.event.DocumentUpdatedEvent;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.Event;

import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Grows the range of a page's latest approval one save at a time: when the saved version follows
 * the range's last version and every difference between them is whitelisted, the approval's {@code toVersion} becomes
 * the saved version. Any miss or failure leaves the range where it was, so the saved version is a draft (failing
 * closed). Unlike the other listeners it also handles the extension's own page saves, archiving and restoring, so their
 * whitelisted hidden-flag change keeps an approved page covered.
 *
 * @version $Id$
 */
@Component
@Named(CoverageListener.NAME)
@Singleton
public class CoverageListener extends AbstractEventListener
{
    /**
     * The listener's name.
     */
    public static final String NAME = "org.xwiki.contrib.pageapproval.internal.listener.CoverageListener";

    @Inject
    private ApprovalRecords approvalRecords;

    @Inject
    private VersionHistory versionHistory;

    @Inject
    private WhitelistComparator comparator;

    @Inject
    private ApprovalConfiguration configuration;

    @Inject
    private Logger logger;

    /**
     * Listens to page saves.
     */
    public CoverageListener()
    {
        super(NAME, new DocumentUpdatedEvent());
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        XWikiDocument saved = (XWikiDocument) source;
        XWikiDocument previous = saved.getOriginalDocument();
        DocumentReference page = saved.getDocumentReference();
        // Only a page's default-locale document is under approval; a terminal page has no records.
        if (previous == null || !Locale.ROOT.equals(saved.getLocale()) || ApprovalReferences.child(page) == null) {
            return;
        }
        try {
            Records stored = this.approvalRecords.load(page);
            if (!stored.exists()) {
                return;
            }
            List<VersionInfo> history = this.versionHistory.get(saved);
            // Checked before the comparison, which is the costly step, then again under the lock.
            if (!followsRange(ApprovalStateCalculator.compute(history, stored.getEvents()), previous.getVersion())
                || !this.comparator.isWhitelisted(previous, saved, this.configuration.getWhitelistedClasses())) {
                return;
            }
            this.approvalRecords.update(page, current -> extend(current, history, previous.getVersion(),
                saved.getVersion()), WriteMode.SILENT, "Covered version " + saved.getVersion());
        } catch (Exception e) {
            this.logger.warn("Failed to extend the approval of [{}] to version [{}]; that version is a draft.", page,
                saved.getVersion(), e);
        }
    }

    private static boolean followsRange(ApprovalState state, String previousVersion)
    {
        ApprovalState.Range latest = state.getLatestApproval();
        return state.isUnderApproval() && latest != null && latest.getToVersion().equals(previousVersion);
    }

    private static Records extend(Records current, List<VersionInfo> history, String previousVersion,
        String savedVersion)
    {
        ApprovalState state = ApprovalStateCalculator.compute(history, current.getEvents());
        if (!followsRange(state, previousVersion)) {
            // Changed while waiting for the lock: nothing to extend, and nothing is saved.
            return current;
        }
        ApprovalEvent approval = state.getLatestApproval().getEvent();
        List<ApprovalEvent> events = new ArrayList<>();
        for (ApprovalEvent event : current.getEvents()) {
            events.add(event.getNumber() == approval.getNumber()
                ? event.toBuilder().toVersion(savedVersion).build() : event);
        }
        return current.withEvents(events);
    }
}
