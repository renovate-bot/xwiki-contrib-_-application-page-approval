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
import java.util.Comparator;
import java.util.List;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.doc.XWikiDocumentArchive;
import com.xpn.xwiki.doc.rcs.XWikiRCSNodeInfo;

/**
 * Reads a page's history, oldest first, as {@link VersionInfo}s: the order that decides "latest" and "before" in the
 * approval rules, never string order.
 *
 * @version $Id$
 */
@Component(roles = VersionHistory.class)
@Singleton
public class VersionHistory
{
    private static final String VERSION_SEPARATOR = "\\.";

    @Inject
    private Provider<XWikiContext> contextProvider;

    /**
     * @param document a page, at its current version
     * @return its versions, oldest first; the current version is always the last one
     * @throws XWikiException when the archive cannot be loaded
     */
    public List<VersionInfo> get(XWikiDocument document) throws XWikiException
    {
        XWikiDocumentArchive archive = document.getDocumentArchive(this.contextProvider.get());
        List<XWikiRCSNodeInfo> nodes = archive == null ? new ArrayList<>() : new ArrayList<>(archive.getNodes());
        List<VersionInfo> history = new ArrayList<>();
        for (XWikiRCSNodeInfo node : nodes) {
            history.add(new VersionInfo(node.getVersion().toString(), node.getDate()));
        }
        // An explicit numeric order: JRCS's own Version ordering is newest first.
        history.sort(Comparator.comparing(VersionInfo::getNumber, VersionHistory::compareVersions));
        // The archive is written before the save events fire, but a document read before its archive was (or a new
        // one) still has a current version, which is the last of the history.
        if (!document.isNew()
            && history.stream().noneMatch(version -> version.getNumber().equals(document.getVersion()))) {
            history.add(new VersionInfo(document.getVersion(), document.getDate()));
        }
        return history;
    }

    /**
     * Compares version numbers part by part, numerically: {@code 1.9} comes before {@code 1.10}.
     *
     * @param first a version number
     * @param second another version number
     * @return a negative number, zero or a positive number as the first is older, the same or newer
     */
    public static int compareVersions(String first, String second)
    {
        String[] firstParts = first.split(VERSION_SEPARATOR);
        String[] secondParts = second.split(VERSION_SEPARATOR);
        for (int index = 0; index < Math.min(firstParts.length, secondParts.length); index++) {
            int order = Integer.compare(Integer.parseInt(firstParts[index]), Integer.parseInt(secondParts[index]));
            if (order != 0) {
                return order;
            }
        }
        return Integer.compare(firstParts.length, secondParts.length);
    }
}
