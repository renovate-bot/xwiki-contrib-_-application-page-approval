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
package org.xwiki.contrib.pageapproval.internal.job;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalConfiguration;
import org.xwiki.contrib.pageapproval.internal.ApprovalEntry;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ApprovalReferences;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.contrib.pageapproval.internal.VersionHistory;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReferenceSerializer;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.query.Query;
import org.xwiki.query.QueryException;
import org.xwiki.query.QueryManager;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link InitializationJob}: its three outcomes, later runs, and the
 * class list recorded only after a complete run.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
class InitializationJobTest
{
    private static final WikiReference WIKI = new WikiReference(TestClasses.WIKI);

    private static final DocumentReference FICHE_CLASS = new DocumentReference(TestClasses.WIKI, "Demandes", "FicheClass");

    private static final DocumentReference OLD_CLASS = new DocumentReference(TestClasses.WIKI, "Demandes", "OldClass");

    private static final DocumentReference NEW_PAGE = page("New");

    private static final DocumentReference ENTERED_PAGE = page("Entered");

    private static final DocumentReference OLD_PAGE = page("Old");

    private static final DocumentReference FAILING_PAGE = page("Failing");

    private static final DocumentReference RACING_PAGE = page("Racing");

    private static final DocumentReference TERMINAL = new DocumentReference(TestClasses.WIKI, "Demandes", "Terminal");

    private static final DocumentReference JOB_PAGE = new DocumentReference(ApprovalReferences.INITIALIZATION_JOB_PAGE,
        WIKI);

    private static final Date D11 = new Date(1_790_000_000_000L);

    /**
     * The record page's effective metadata author, whose rights its code would run with.
     */
    private static final DocumentReference OWNER = new DocumentReference(TestClasses.WIKI, "XWiki", "Owner");

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private InitializationJob job;

    @MockComponent
    private ApprovalConfiguration configuration;

    @MockComponent
    private ApprovalEntry approvalEntry;

    @MockComponent
    private ApprovalRecords approvalRecords;

    @MockComponent
    private VersionHistory versionHistory;

    @MockComponent
    private QueryManager queryManager;

    private final Query query = mock(Query.class);

    @BeforeEach
    void setUp() throws Exception
    {
        this.oldcore.getXWikiContext().setWikiId(TestClasses.WIKI);
        when(this.configuration.getWorkflowClasses()).thenReturn(new LinkedHashSet<>(List.of(FICHE_CLASS, OLD_CLASS)));
        when(this.queryManager.createQuery(anyString(), anyString())).thenReturn(this.query);
        when(this.query.bindValue(anyString(), any())).thenReturn(this.query);
        when(this.query.setWiki(anyString())).thenReturn(this.query);
        when(this.versionHistory.get(any())).thenReturn(List.of(new VersionInfo("1.1", D11)));
        when(this.approvalRecords.load(any())).thenReturn(Records.none());
        when(this.approvalRecords.load(ENTERED_PAGE)).thenReturn(Records.existing().withEvents(
            List.of(ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", D11).build())));
        when(this.approvalEntry.enter(any(), anyBoolean())).thenReturn(true);
        save(NEW_PAGE, FICHE_CLASS, OLD_CLASS);
        save(ENTERED_PAGE, FICHE_CLASS);
        save(OLD_PAGE, OLD_CLASS);
        save(FAILING_PAGE, FICHE_CLASS);
        save(RACING_PAGE, FICHE_CLASS);
        save(TERMINAL, FICHE_CLASS);
        declareRecordClass();
        when(this.approvalEntry.enter(document(FAILING_PAGE), true)).thenThrow(new IllegalStateException("broken"));
        when(this.approvalEntry.enter(document(RACING_PAGE), true)).thenReturn(false);
        // The previous run listed OldClass only: FicheClass was added since.
        XWikiDocument jobPage = new XWikiDocument(JOB_PAGE);
        BaseObject record = new BaseObject();
        record.setXClassReference(ApprovalReferences.INITIALIZATION_JOB_CLASS);
        record.setStringListValue("initializedClasses", List.of("Demandes.OldClass"));
        jobPage.addXObject(record);
        jobPage.setAuthorReference(OWNER);
        this.oldcore.getSpyXWiki().saveDocument(jobPage, this.oldcore.getXWikiContext());
    }

    @Test
    void entersSkipsAndListsThenRecordsTheClasses() throws Exception
    {
        List<Object> found = rows(NEW_PAGE, ENTERED_PAGE, OLD_PAGE, FAILING_PAGE, RACING_PAGE,
            TERMINAL);
        when(this.query.execute()).thenReturn(found);

        InitializationStatus status = run();

        assertEquals(List.of(NEW_PAGE), status.getEntered());
        // Already under approval, or entered by someone else between the query and the lock.
        assertEquals(List.of(ENTERED_PAGE, RACING_PAGE), status.getSkipped());
        // Only an already initialized class; a failed entry; terminal.
        assertEquals(List.of(OLD_PAGE, FAILING_PAGE, TERMINAL), status.getReported());
        verify(this.approvalEntry).enter(document(NEW_PAGE), true);
        verify(this.approvalEntry, never()).enter(document(OLD_PAGE), true);
        verify(this.approvalEntry, never()).enter(document(TERMINAL), true);
        verify(this.query).bindValue("classes", List.of("Demandes.FicheClass", "Demandes.OldClass"));
        assertEquals(List.of("Demandes.FicheClass", "Demandes.OldClass"), recorded("initializedClasses"));
        assertEquals(List.of("Demandes.Failing.WebHome"), recorded("retryPages"));
        assertEquals(OWNER, document(JOB_PAGE).getAuthorReference(), "the record page keeps its effective author");
        assertEquals("Failed to enter [xwiki:Demandes.Failing.WebHome] in the approval workflow; the next run retries "
            + "it.", this.logCapture.getMessage(0));
    }

    @Test
    void theNextRunRetriesAPageWhoseEntryFailed() throws Exception
    {
        List<Object> found = rows(OLD_PAGE, FAILING_PAGE);
        when(this.query.execute()).thenReturn(found);
        run();
        this.logCapture.getMessage(0);
        XWikiDocument failing = document(FAILING_PAGE);
        doReturn(true).when(this.approvalEntry).enter(failing, true);

        InitializationStatus status = run();

        // Both classes are recorded now: only the retried page enters; the OldClass-only page is still listed.
        assertEquals(List.of(FAILING_PAGE), status.getEntered());
        assertEquals(List.of(OLD_PAGE), status.getReported());
        assertEquals(List.of(), recorded("retryPages"));
    }

    @Test
    void aReadFailureIsRetriedOnlyOnAPageTheJobMeantToEnter() throws Exception
    {
        List<Object> found = rows(OLD_PAGE, NEW_PAGE);
        when(this.query.execute()).thenReturn(found);
        when(this.approvalRecords.load(OLD_PAGE)).thenThrow(new XWikiException());
        when(this.approvalRecords.load(NEW_PAGE)).thenThrow(new XWikiException());

        InitializationStatus first = run();

        assertEquals(List.of(OLD_PAGE, NEW_PAGE), first.getReported());
        // Only the page carrying the class added since the last run was to be entered, so only it is retried.
        assertEquals(List.of("Demandes.New.WebHome"), recorded("retryPages"));
        assertEquals("Failed to read the approval state of [xwiki:Demandes.Old.WebHome]; it is reported.",
            this.logCapture.getMessage(0));
        assertEquals("Failed to enter [xwiki:Demandes.New.WebHome] in the approval workflow; the next run retries it.",
            this.logCapture.getMessage(1));
        doReturn(Records.none()).when(this.approvalRecords).load(OLD_PAGE);
        doReturn(Records.none()).when(this.approvalRecords).load(NEW_PAGE);

        InitializationStatus second = run();

        // Both classes are recorded now: the OldClass-only page stays reported rather than approved as is.
        assertEquals(List.of(NEW_PAGE), second.getEntered());
        assertEquals(List.of(OLD_PAGE), second.getReported());
    }

    @Test
    void aRunThatFailsRecordsNothing() throws Exception
    {
        when(this.query.execute()).thenThrow(new QueryException("down", this.query, null));

        assertThrows(QueryException.class, this::run);

        assertEquals(List.of("Demandes.OldClass"), recorded("initializedClasses"));
    }

    @Test
    void withNoWorkflowClassNothingIsQueried() throws Exception
    {
        when(this.configuration.getWorkflowClasses()).thenReturn(new LinkedHashSet<>());

        InitializationStatus status = run();

        assertEquals(List.of(), status.getEntered());
        verify(this.queryManager, never()).createQuery(anyString(), anyString());
    }

    private InitializationStatus run() throws Exception
    {
        this.job.initialize(new InitializationRequest(WIKI));
        this.job.runInternal();
        return this.job.getStatus();
    }

    /**
     * The query's rows for these pages, as the store returns them: each page's name with each listed class it carries.
     */
    private List<Object> rows(DocumentReference... pages) throws Exception
    {
        EntityReferenceSerializer<String> local =
            this.oldcore.getMocker().getInstance(EntityReferenceSerializer.TYPE_STRING, "local");
        List<Object> rows = new ArrayList<>();
        for (DocumentReference page : pages) {
            for (DocumentReference type : document(page).getXObjects().keySet()) {
                rows.add(new Object[] {local.serialize(page), local.serialize(type)});
            }
        }
        return rows;
    }

    private List<String> recorded(String property) throws Exception
    {
        XWikiContext xcontext = this.oldcore.getXWikiContext();
        return xcontext.getWiki().getDocument(JOB_PAGE, xcontext)
            .getXObject(ApprovalReferences.INITIALIZATION_JOB_CLASS).getListValue(property);
    }

    /**
     * The record's class as the XAR declares it: two relational static lists.
     */
    private void declareRecordClass() throws Exception
    {
        XWikiDocument classPage = new XWikiDocument(
            new DocumentReference(ApprovalReferences.INITIALIZATION_JOB_CLASS, WIKI));
        for (String property : List.of("initializedClasses", "retryPages")) {
            classPage.getXClass().addStaticListField(property, property, 60, true, true, "", "input", "|");
        }
        this.oldcore.getSpyXWiki().saveDocument(classPage, this.oldcore.getXWikiContext());
    }

    private XWikiDocument document(DocumentReference reference) throws Exception
    {
        XWikiContext xcontext = this.oldcore.getXWikiContext();
        return xcontext.getWiki().getDocument(reference, xcontext);
    }

    private void save(DocumentReference reference, DocumentReference... types) throws Exception
    {
        XWikiDocument document = new XWikiDocument(reference);
        for (DocumentReference type : types) {
            BaseObject object = new BaseObject();
            object.setXClassReference(type);
            document.addXObject(object);
        }
        this.oldcore.getSpyXWiki().saveDocument(document, this.oldcore.getXWikiContext());
    }

    private static DocumentReference page(String name)
    {
        return new DocumentReference(TestClasses.WIKI, List.of("Demandes", name), "WebHome");
    }
}
