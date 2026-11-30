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

import java.util.Date;
import java.util.List;
import java.util.Locale;

import javax.inject.Named;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.bridge.event.DocumentDeletedEvent;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.refactoring.job.MoveRequest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link JoblessRenames}: which deletion and creation pairs are renames.
 *
 * @version $Id$
 */
@OldcoreTest
class JoblessRenamesTest
{
    private static final DocumentReference OLD = new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Old"),
        "WebHome");

    private static final DocumentReference NEW = new DocumentReference(TestClasses.WIKI, List.of("Demandes", "New"),
        "WebHome");

    private static final Date DATE = new Date(1_790_000_000_000L);

    @InjectMockComponents
    @Named(JoblessRenames.NAME)
    private JoblessRenames renames;

    @MockComponent
    private Execution execution;

    @MockComponent
    private JobContext jobContext;

    @BeforeEach
    void setUp()
    {
        when(this.execution.getContext()).thenReturn(new ExecutionContext());
    }

    @Test
    void listensToDeletions()
    {
        assertTrue(this.renames.getEvents().stream().anyMatch(registered -> registered.matches(
            new DocumentDeletedEvent(OLD))));
    }

    @Test
    void aCreationWithTheDeletedPagesVersionAndDateIsItsRename()
    {
        deleted(OLD, "2.3", DATE);

        assertEquals(OLD, this.renames.renamedFrom(page(NEW, "2.3", DATE)));
        assertNull(this.renames.renamedFrom(page(NEW, "2.3", new Date(DATE.getTime() + 1000))), "another date");
        assertNull(this.renames.renamedFrom(page(NEW, "2.4", DATE)), "another version");
    }

    @Test
    void aPageDeletedAndCreatedAgainAtItsReferenceIsNoRename()
    {
        deleted(OLD, "2.3", DATE);

        assertNull(this.renames.renamedFrom(page(OLD, "2.3", DATE)));
    }

    @Test
    void aMoveJobsRenamesAreLeftToItsEvents()
    {
        deleted(OLD, "2.3", DATE);
        Job job = mock(Job.class);
        when(job.getRequest()).thenReturn(new MoveRequest());
        when(this.jobContext.getCurrentJob()).thenReturn(job);

        assertNull(this.renames.renamedFrom(page(NEW, "2.3", DATE)));
    }

    @Test
    void aDeletedTranslationIsNotRecorded()
    {
        XWikiDocument translation = page(OLD, "2.3", DATE);
        translation.setLocale(Locale.FRENCH);
        this.renames.onEvent(new DocumentDeletedEvent(OLD), blank(translation), null);

        assertNull(this.renames.renamedFrom(page(NEW, "2.3", DATE)));
    }

    private void deleted(DocumentReference reference, String version, Date date)
    {
        this.renames.onEvent(new DocumentDeletedEvent(reference), blank(page(reference, version, date)), null);
    }

    private static XWikiDocument blank(XWikiDocument deleted)
    {
        XWikiDocument blank = new XWikiDocument(deleted.getDocumentReference());
        blank.setOriginalDocument(deleted);
        return blank;
    }

    private static XWikiDocument page(DocumentReference reference, String version, Date date)
    {
        XWikiDocument page = new XWikiDocument(reference);
        page.setVersion(version);
        page.setDate(date);
        return page;
    }
}
