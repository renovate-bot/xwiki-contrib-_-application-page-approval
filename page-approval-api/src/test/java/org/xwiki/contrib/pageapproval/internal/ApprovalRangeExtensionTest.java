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
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.DocumentRevisionProvider;
import com.xpn.xwiki.doc.XWikiDocument;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the failure path of {@link ApprovalRangeExtension}; its extension rule runs through the fixtures of
 * {@code actions.yaml} in {@link ApprovalActionsTest}.
 *
 * @version $Id$
 */
@ComponentTest
class ApprovalRangeExtensionTest
{
    private static final DocumentReference PAGE = new DocumentReference("xwiki", List.of("Demandes", "F1"), "WebHome");

    @InjectMockComponents
    private ApprovalRangeExtension extension;

    @MockComponent
    private DocumentRevisionProvider revisionProvider;

    @MockComponent
    private WhitelistComparator comparator;

    @MockComponent
    private ApprovalConfiguration configuration;

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @Test
    void versionThatCannotBeLoadedEndsTheRange() throws Exception
    {
        XWikiDocument page = new XWikiDocument(PAGE);
        List<VersionInfo> history = List.of(new VersionInfo("1.1", new Date(1000L)),
            new VersionInfo("1.2", new Date(2000L)), new VersionInfo("1.3", new Date(3000L)));
        when(this.configuration.getWhitelistedClasses()).thenReturn(Set.of());
        when(this.revisionProvider.getRevision(page, "1.1")).thenReturn(new XWikiDocument(PAGE));
        when(this.revisionProvider.getRevision(page, "1.2")).thenReturn(new XWikiDocument(PAGE));
        when(this.revisionProvider.getRevision(eq(page), eq("1.3"))).thenThrow(new XWikiException());
        when(this.comparator.isWhitelisted(any(), any(), any())).thenReturn(true);

        assertEquals("1.2", this.extension.extend(page, history, "1.1"));
        assertEquals("Failed to load a version of [xwiki:Demandes.F1.WebHome]; the new approval covers up to "
            + "version [1.2].", this.logCapture.getMessage(0));
    }

    @Test
    void unknownVersionCoversOnlyItself()
    {
        assertEquals("9.9", this.extension.extend(new XWikiDocument(PAGE), List.of(), "9.9"));
    }
}
