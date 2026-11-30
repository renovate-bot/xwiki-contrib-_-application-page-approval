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

import java.util.List;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;

import com.xpn.xwiki.doc.DocumentRevisionProvider;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Extends a new approval's range at approval time over the whitelisted versions saved on top of the approved one, such
 * as a comment on a submitted draft: each later version is compared with the one before it, from the
 * archive, and the range stops at the first that is not whitelisted. This is the only comparison that loads versions
 * from the archive; it runs once per approval.
 *
 * @version $Id$
 */
@Component(roles = ApprovalRangeExtension.class)
@Singleton
public class ApprovalRangeExtension
{
    @Inject
    private DocumentRevisionProvider revisionProvider;

    @Inject
    private WhitelistComparator comparator;

    @Inject
    private ApprovalConfiguration configuration;

    @Inject
    private Logger logger;

    /**
     * @param page the page, at its current version
     * @param history its history, oldest first
     * @param approvedVersion the version being approved
     * @return the last version the new range covers; the approved version itself when the next one is not whitelisted
     *     or cannot be compared (failing closed)
     */
    public String extend(XWikiDocument page, List<VersionInfo> history, String approvedVersion)
    {
        int start = -1;
        for (int index = 0; index < history.size(); index++) {
            if (history.get(index).getNumber().equals(approvedVersion)) {
                start = index;
            }
        }
        if (start < 0) {
            return approvedVersion;
        }
        Set<DocumentReference> whitelist = this.configuration.getWhitelistedClasses();
        String toVersion = approvedVersion;
        try {
            XWikiDocument previous = this.revisionProvider.getRevision(page, approvedVersion);
            for (int index = start + 1; index < history.size(); index++) {
                XWikiDocument next = this.revisionProvider.getRevision(page, history.get(index).getNumber());
                if (previous == null || next == null || !this.comparator.isWhitelisted(previous, next, whitelist)) {
                    break;
                }
                toVersion = history.get(index).getNumber();
                previous = next;
            }
        } catch (Exception e) {
            // Any failure, not only a load one, ends the range where it is (failing closed).
            this.logger.warn("Failed to load a version of [{}]; the new approval covers up to version [{}].",
                page.getDocumentReference(), toVersion, e);
        }
        return toVersion;
    }
}
