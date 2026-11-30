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
import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.suigeneris.jrcs.rcs.Version;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.junit5.mockito.InjectMockComponents;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.doc.XWikiDocumentArchive;
import com.xpn.xwiki.doc.rcs.XWikiRCSNodeId;
import com.xpn.xwiki.doc.rcs.XWikiRCSNodeInfo;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link VersionHistory}.
 *
 * @version $Id$
 */
@OldcoreTest
class VersionHistoryTest
{
    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private VersionHistory versionHistory;

    @Test
    void versionsInNumericOrderWithTheirDates() throws Exception
    {
        XWikiDocument document = page("1.10");
        archive(document, "1.10", "1.1", "1.9");

        List<VersionInfo> history = this.versionHistory.get(document);

        assertEquals(List.of("1.1", "1.9", "1.10"),
            history.stream().map(VersionInfo::getNumber).collect(Collectors.toList()));
        assertEquals(new Date(9000L), history.get(1).getDate());
    }

    @Test
    void currentVersionMissingFromTheArchiveIsLast() throws Exception
    {
        XWikiDocument document = page("1.3");
        document.setDate(new Date(3000L));
        archive(document, "1.1", "1.2");

        List<VersionInfo> history = this.versionHistory.get(document);

        assertEquals(List.of("1.1", "1.2", "1.3"),
            history.stream().map(VersionInfo::getNumber).collect(Collectors.toList()));
        assertEquals(new Date(3000L), history.get(2).getDate());
    }

    private XWikiDocument page(String version)
    {
        XWikiDocument document =
            new XWikiDocument(new DocumentReference("xwiki", List.of("Demandes", "Fiche1"), "WebHome"));
        document.setNew(false);
        document.setVersion(version);
        return document;
    }

    private void archive(XWikiDocument document, String... versions)
    {
        List<XWikiRCSNodeInfo> nodes = new ArrayList<>();
        for (String version : versions) {
            XWikiRCSNodeInfo node = new XWikiRCSNodeInfo(new XWikiRCSNodeId(document.getId(), new Version(version)));
            // The minor number in milliseconds, so each version has its own date.
            node.setDate(new Date(Long.parseLong(version.substring(version.indexOf('.') + 1)) * 1000L));
            nodes.add(node);
        }
        XWikiDocumentArchive archive = new XWikiDocumentArchive(document.getId());
        archive.setNodes(nodes);
        document.setDocumentArchive(archive);
    }
}
