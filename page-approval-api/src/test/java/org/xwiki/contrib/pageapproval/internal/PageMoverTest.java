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
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link PageMover}.
 *
 * @version $Id$
 */
@OldcoreTest
class PageMoverTest
{
    private static final DocumentReference SOURCE = new DocumentReference("xwiki", List.of("A", "F1"), "Approvals");

    private static final DocumentReference TARGET = new DocumentReference("xwiki", List.of("B", "F1"), "Approvals");

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private PageMover pageMover;

    @MockComponent
    private ApprovalWriteMarker writeMarker;

    @BeforeEach
    void setUp() throws Exception
    {
        when(this.writeMarker.run(any())).thenAnswer(invocation -> ((Callable<?>) invocation.getArgument(0)).call());
    }

    @Test
    void movesWithoutOverwritingInsideTheMarker() throws Exception
    {
        doReturn(true).when(this.oldcore.getSpyXWiki()).renameDocument(eq(SOURCE), eq(TARGET), eq(false), any(),
            any(), any(XWikiContext.class));

        this.pageMover.move(SOURCE, TARGET);

        verify(this.writeMarker).run(any());
        verify(this.oldcore.getSpyXWiki()).renameDocument(eq(SOURCE), eq(TARGET), eq(false), eq(List.of()),
            eq(List.of()), any(XWikiContext.class));
    }

    @Test
    void aRenameThatDidNothingIsAFailure() throws Exception
    {
        doReturn(false).when(this.oldcore.getSpyXWiki()).renameDocument(eq(SOURCE), eq(TARGET), eq(false), any(),
            any(), any(XWikiContext.class));

        assertThrows(IllegalStateException.class, () -> this.pageMover.move(SOURCE, TARGET));
    }

    @Test
    void deletesAnExistingPageToTheRecycleBinInsideTheMarker() throws Exception
    {
        this.oldcore.getSpyXWiki().saveDocument(new XWikiDocument(SOURCE), this.oldcore.getXWikiContext());
        doReturn(null).when(this.oldcore.getSpyXWiki()).getDocument(eq(TARGET), any(XWikiContext.class));

        this.pageMover.delete(SOURCE);

        verify(this.writeMarker).run(any());
        verify(this.oldcore.getSpyXWiki()).deleteDocument(any(XWikiDocument.class), any(XWikiContext.class));
    }

    @Test
    void aMissingPageIsNotDeleted() throws Exception
    {
        this.pageMover.delete(TARGET);

        verify(this.writeMarker, never()).run(any());
    }
}
