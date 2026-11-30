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
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalConfiguration;
import org.xwiki.contrib.pageapproval.internal.ApprovalEntry;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.ReadRestriction;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.RecordsChange;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.contrib.pageapproval.internal.WriteMode;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.xwiki.contrib.pageapproval.internal.TestClasses.restriction;

/**
 * Unit tests for {@link CreatedPages}.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
class CreatedPagesTest
{
    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final DocumentReference TERMINAL =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "Notes");

    private static final DocumentReference FICHE_CLASS =
        new DocumentReference(TestClasses.WIKI, "Demandes", "FicheClass");

    private static final DocumentReference CREATOR = new DocumentReference(TestClasses.WIKI, "XWiki", "Alice");

    private static final Date D11 = new Date(1_790_000_000_000L);

    private static final Records.Rule APPROVERS =
        new Records.Rule(List.of("edit"), List.of("XWiki.Approvers"), List.of(), true);

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @InjectMockComponents
    private CreatedPages createdPages;

    @MockComponent
    private ApprovalEntry approvalEntry;

    @MockComponent
    private ApprovalRecords approvalRecords;

    @MockComponent
    private ReadRestriction readRestriction;

    @MockComponent
    private ApprovalConfiguration configuration;

    @MockComponent
    private PageStates pageStates;

    private XWikiDocument page;

    private Records leftover;

    @BeforeEach
    void setUp() throws Exception
    {
        this.page = fiche(PAGE);
        when(this.configuration.getWorkflowClasses()).thenReturn(Set.of(FICHE_CLASS));
        when(this.pageStates.history(any())).thenReturn(List.of(new VersionInfo("1.1", D11)));
        when(this.pageStates.page(PAGE)).thenReturn(this.page);
        when(this.approvalRecords.load(any())).thenReturn(Records.none());
        // A deleted page's child: its enter names a version this page does not have; its restriction is number 5.
        this.leftover = Records.existing().withEvents(List.of(enter(new Date(1000L)))).withRules(List.of(APPROVERS))
            .withSummary(Records.Summary.EMPTY.withRestriction(restriction(5)));
        when(this.approvalRecords.update(any(), any(), any(), anyString())).thenReturn(Records.existing());
        when(this.approvalRecords.withLock(any(), any(), any()))
            .thenAnswer(invocation -> ((java.util.concurrent.Callable<?>) invocation.getArgument(2)).call());
    }

    @Test
    void aCreatedPageCarryingAWorkflowClassEnters() throws Exception
    {
        when(this.approvalRecords.load(PAGE)).thenReturn(this.leftover);

        this.createdPages.created(this.page);

        verify(this.approvalEntry).enter(this.page, false);
        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void aPageCarryingSeveralWorkflowClassesEntersOnce() throws Exception
    {
        DocumentReference otherClass = new DocumentReference(TestClasses.WIKI, "Demandes", "OtherClass");
        when(this.configuration.getWorkflowClasses()).thenReturn(Set.of(FICHE_CLASS, otherClass));
        BaseObject other = new BaseObject();
        other.setXClassReference(otherClass);
        this.page.addXObject(other);

        this.createdPages.created(this.page);

        verify(this.approvalEntry, times(1)).enter(this.page, false);
    }

    @Test
    void aPageAlreadyUnderApprovalIsLeftAlone() throws Exception
    {
        when(this.approvalRecords.load(PAGE)).thenReturn(Records.existing().withEvents(List.of(enter(D11))));

        this.createdPages.created(this.page);

        verify(this.approvalEntry, never()).enter(any(), anyBoolean());
        verify(this.approvalRecords, never()).update(any(), any(), any(), anyString());
    }

    @Test
    void aPageWithNoWorkflowClassLosesALeftoverRestriction() throws Exception
    {
        when(this.approvalRecords.load(PAGE)).thenReturn(this.leftover);
        // A child the extension wrote: its restriction is one it may remove.
        when(this.approvalRecords.leftoverRestriction(PAGE, this.leftover)).thenReturn(restriction(5));
        when(this.readRestriction.remove(PAGE, restriction(5))).thenReturn(null);

        this.createdPages.created(new XWikiDocument(PAGE));

        verify(this.readRestriction).remove(PAGE, restriction(5));
        assertEquals(null, appliedChange(this.leftover).getSummary().getRestriction());
        verify(this.approvalEntry, never()).enter(any(), anyBoolean());
    }

    @Test
    void aHandMadeLeftoverNamesNoRuleToRemove() throws Exception
    {
        when(this.approvalRecords.load(PAGE)).thenReturn(this.leftover);
        // A child the extension did not write: its summary could name an admin's rule.
        when(this.approvalRecords.leftoverRestriction(PAGE, this.leftover)).thenReturn(null);

        this.createdPages.created(new XWikiDocument(PAGE));

        verify(this.readRestriction, never()).remove(any(), any());
    }

    @Test
    void aTerminalPageUnderAnUnapprovedFicheLeavesTheFicheAlone() throws Exception
    {
        when(this.approvalRecords.load(PAGE)).thenReturn(this.leftover);
        when(this.approvalRecords.load(TERMINAL)).thenReturn(Records.none());

        this.createdPages.created(new XWikiDocument(TERMINAL));

        verify(this.approvalRecords).load(TERMINAL);
        verify(this.readRestriction, never()).remove(any(), any());
        verify(this.approvalRecords, never()).update(any(), any(), any(), anyString());
    }

    @Test
    void aTerminalPageCarryingAWorkflowClassRecordsNothing() throws Exception
    {
        this.createdPages.created(fiche(TERMINAL));

        verify(this.approvalEntry, never()).enter(any(), anyBoolean());
        assertEquals("[xwiki:Demandes.Fiche1.Notes] carries a workflow class but is terminal, so it cannot enter the "
            + "approval workflow; create it as a non-terminal page.", this.logCapture.getMessage(0));
    }

    @Test
    void anUnapprovedCopyWhoseRecordsCameAlongGetsItsRestriction() throws Exception
    {
        this.page.setCreatorReference(CREATOR);
        Records copied = Records.existing().withEvents(List.of(enter(D11))).withRules(List.of(APPROVERS))
            .withSummary(Records.Summary.EMPTY.withRestriction(restriction(6)));
        when(this.approvalRecords.load(PAGE)).thenReturn(copied);
        when(this.readRestriction.write(PAGE, CREATOR, List.of(APPROVERS), restriction(6))).thenReturn(restriction(8));

        this.createdPages.copied(PAGE);

        assertEquals(restriction(8), appliedChange(copied).getSummary().getRestriction());
        verify(this.approvalEntry, never()).enter(any(), anyBoolean());
    }

    @Test
    void aCopyApprovedBeforeTheLockGetsNoRestriction() throws Exception
    {
        Records unapproved = Records.existing().withEvents(List.of(enter(D11))).withRules(List.of(APPROVERS));
        Records approved = unapproved.withEvents(List.of(enter(D11),
            ApprovalEvent.builder(ApprovalAction.APPROVE).number(1).version("1.1", D11).toVersion("1.1").build()));
        when(this.approvalRecords.load(PAGE)).thenReturn(unapproved, approved);

        this.createdPages.copied(PAGE);

        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        verify(this.approvalRecords, never()).update(any(), any(), any(), eq("Wrote the read restriction of the copy"));
    }

    @Test
    void aCreatedPageWithNoChildIsEnteredWithoutReadingItsHistory() throws Exception
    {
        this.createdPages.created(this.page);

        verify(this.approvalEntry).enter(this.page, false);
        verify(this.pageStates, never()).history(any());
    }

    @Test
    void anApprovedCopyNeedsNothing() throws Exception
    {
        when(this.approvalRecords.load(PAGE)).thenReturn(Records.existing().withEvents(List.of(enter(D11),
            ApprovalEvent.builder(ApprovalAction.APPROVE).number(1).version("1.1", D11).toVersion("1.1").build())));

        this.createdPages.copied(PAGE);

        verify(this.readRestriction, never()).write(any(), any(), any(), any());
        verify(this.approvalEntry, never()).enter(any(), anyBoolean());
        // The copied child is still taken from the copier, its creator.
        verify(this.approvalRecords).update(eq(PAGE), any(), eq(WriteMode.REPORT), eq("Protected the copied records"));
    }

    @Test
    void aCopyWhoseRecordsDidNotComeEntersAfresh() throws Exception
    {
        this.createdPages.copied(PAGE);

        verify(this.approvalEntry).enter(this.page, false);
    }

    @Test
    void aCopyDeletedBeforeItsJobEndedIsSkipped() throws Exception
    {
        when(this.pageStates.page(PAGE)).thenReturn(null);

        this.createdPages.copied(PAGE);

        verify(this.approvalRecords, never()).load(any());
    }

    private Records appliedChange(Records current) throws Exception
    {
        org.mockito.ArgumentCaptor<RecordsChange> change = org.mockito.ArgumentCaptor.forClass(RecordsChange.class);
        verify(this.approvalRecords).update(eq(PAGE), change.capture(), eq(WriteMode.REPORT), anyString());
        return change.getValue().apply(current);
    }

    private static boolean anyBoolean()
    {
        return org.mockito.ArgumentMatchers.anyBoolean();
    }

    private static ApprovalEvent enter(Date versionDate)
    {
        return ApprovalEvent.builder(ApprovalAction.ENTER).number(0).version("1.1", versionDate).build();
    }

    private static XWikiDocument fiche(DocumentReference reference)
    {
        XWikiDocument document = new XWikiDocument(reference);
        BaseObject object = new BaseObject();
        object.setXClassReference(FICHE_CLASS);
        document.addXObject(object);
        return document;
    }
}
