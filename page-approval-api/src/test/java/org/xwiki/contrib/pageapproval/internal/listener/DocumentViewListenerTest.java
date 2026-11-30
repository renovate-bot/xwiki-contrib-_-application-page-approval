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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalRecords;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.TestClasses;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.bridge.event.ActionExecutingEvent;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.web.XWikiRequest;
import com.xpn.xwiki.web.XWikiResponse;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link DocumentViewListener}.
 *
 * @version $Id$
 */
@OldcoreTest
class DocumentViewListenerTest
{
    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final List<VersionInfo> HISTORY = List.of(new VersionInfo("1.1", new Date(1000L)),
        new VersionInfo("1.2", new Date(2000L)), new VersionInfo("1.3", new Date(3000L)));

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private DocumentViewListener listener;

    @MockComponent
    private ApprovalRecords approvalRecords;

    @MockComponent
    private PageStates pageStates;

    private XWikiContext xcontext;

    private XWikiRequest request;

    private XWikiResponse response;

    private XWikiDocument page;

    @BeforeEach
    void setUp() throws Exception
    {
        this.xcontext = this.oldcore.getXWikiContext();
        this.request = mock(XWikiRequest.class);
        this.response = mock(XWikiResponse.class);
        this.xcontext.setRequest(this.request);
        this.xcontext.setResponse(this.response);
        this.xcontext.setAction("view");
        this.page = spy(new XWikiDocument(PAGE));
        this.page.setNew(false);
        this.page.setVersion("1.3");
        doReturn("/view/redirected").when(this.page).getURL(eq("view"), anyString(), any(XWikiContext.class));
        this.xcontext.setDoc(this.page);
        when(this.pageStates.history(any())).thenReturn(HISTORY);
        // Approved at 1.2, covered up to 1.2: the current version 1.3 is a draft.
        when(this.approvalRecords.load(PAGE)).thenReturn(Records.existing().withEvents(List.of(
            event(ApprovalAction.ENTER, 0, "1.1", 1000L),
            event(ApprovalAction.APPROVE, 1, "1.2", 2000L).toBuilder().toVersion("1.2").build())));
    }

    @Test
    void aPlainViewIsRedirectedToTheLatestCoveredVersion() throws Exception
    {
        when(this.request.getQueryString()).thenReturn("language=fr");

        assertTrue(view());

        verify(this.page).getURL("view", "language=fr&rev=1.2", this.xcontext);
        verify(this.response).sendRedirect("/view/redirected");
    }

    @Test
    void aRequestNamingWhatToDisplayIsNotRedirected() throws Exception
    {
        for (String parameter : List.of("rev", "xpage", "viewer", "sheet")) {
            this.request = mock(XWikiRequest.class);
            when(this.request.getParameter(parameter)).thenReturn("x");
            this.xcontext.setRequest(this.request);

            assertFalse(view(), parameter);
        }
        verify(this.response, never()).sendRedirect(anyString());
    }

    @Test
    void aPageWhoseCoveredVersionIsCurrentIsNotRedirected() throws Exception
    {
        this.page.setVersion("1.2");

        assertFalse(view());
    }

    @Test
    void aPageWithNoApprovedVersionIsNotRedirected() throws Exception
    {
        when(this.approvalRecords.load(PAGE))
            .thenReturn(Records.existing().withEvents(List.of(event(ApprovalAction.ENTER, 0, "1.1", 1000L))));

        assertFalse(view());
    }

    @Test
    void aPageNotUnderApprovalIsNotRedirected() throws Exception
    {
        when(this.approvalRecords.load(PAGE)).thenReturn(Records.none());

        assertFalse(view());
        verify(this.pageStates, never()).history(any());
    }

    private boolean view()
    {
        ActionExecutingEvent event = new ActionExecutingEvent("view");
        this.listener.onEvent(event, this.page, this.xcontext);
        return event.isCanceled();
    }

    private static ApprovalEvent event(ApprovalAction action, int number, String version, long date)
    {
        return ApprovalEvent.builder(action).number(number).version(version, new Date(date)).build();
    }

    @Test
    void receivesViewsOnly()
    {
        assertTrue(listensTo(new ActionExecutingEvent("view")));
        assertFalse(listensTo(new ActionExecutingEvent("edit")));
    }

    /**
     * @return whether the listener receives the event: a listener gets only the events it registered
     */
    private boolean listensTo(org.xwiki.observation.event.Event event)
    {
        return this.listener.getEvents().stream().anyMatch(registered -> registered.matches(event));
    }
}
