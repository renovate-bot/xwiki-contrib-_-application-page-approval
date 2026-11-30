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

import org.xwiki.model.reference.DocumentReference;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.classes.BaseClass;
import com.xpn.xwiki.test.MockitoOldcore;

/**
 * Declares, in a mocked oldcore's store, the classes the extension writes, with the property types the XAR and oldcore
 * give them, so values go through the same storage a wiki uses.
 *
 * @version $Id$
 */
public final class TestClasses
{
    public static final String WIKI = "xwiki";

    private static final List<String> APPROVAL_SPACE = List.of("XWiki", "PageApproval");

    private static final String DATE_FORMAT = "dd/MM/yyyy HH:mm:ss";

    private TestClasses()
    {
    }

    /**
     * @param number an object number
     * @return the restriction a summary names once the extension wrote that object for the creator {@code XWiki.Alice}
     *     and the approvers group {@code XWiki.Approvers}
     */
    public static Records.Restriction restriction(int number)
    {
        return new Records.Restriction(number, List.of("XWiki.Approvers"), List.of("XWiki.Alice"));
    }

    public static void declare(MockitoOldcore oldcore) throws Exception
    {
        XWikiContext xcontext = oldcore.getXWikiContext();

        XWikiDocument events = new XWikiDocument(new DocumentReference(WIKI, APPROVAL_SPACE, "ApprovalEventClass"));
        BaseClass event = events.getXClass();
        event.addStaticListField("action", "Action", 1, false, false, "enter|submit|approve|reject|archive|restore",
            "select", "|");
        event.addTextField("versionNumber", "Version", 30);
        event.addDateField("versionDate", "Version date", DATE_FORMAT, 0);
        event.addTextField("toVersion", "To version", 30);
        event.addUsersField("user", "User", false);
        event.addDateField("date", "Date", DATE_FORMAT, 0);
        event.addTextAreaField("comment", "Comment", 60, 3);
        oldcore.getSpyXWiki().saveDocument(events, xcontext);

        XWikiDocument summaries =
            new XWikiDocument(new DocumentReference(WIKI, APPROVAL_SPACE, "ApprovalSummaryClass"));
        BaseClass summary = summaries.getXClass();
        summary.addBooleanField("approved", "Approved", "yesno");
        summary.addTextField("candidateVersion", "Candidate version", 30);
        summary.addBooleanField("archived", "Archived", "yesno");
        summary.addNumberField("restrictionObject", "Restriction object", 5, "integer");
        summary.addTextAreaField("restrictionGroups", "Restriction groups", 60, 3);
        summary.addTextAreaField("restrictionUsers", "Restriction users", 60, 3);
        oldcore.getSpyXWiki().saveDocument(summaries, xcontext);

        for (String name : List.of("XWikiRights", "XWikiGlobalRights")) {
            XWikiDocument rights = new XWikiDocument(new DocumentReference(WIKI, "XWiki", name));
            BaseClass rightsClass = rights.getXClass();
            rightsClass.addGroupsField("groups", "Groups");
            rightsClass.addLevelsField("levels", "Levels");
            rightsClass.addUsersField("users", "Users");
            rightsClass.addBooleanField("allow", "Allow/Deny", "allow", Boolean.TRUE);
            oldcore.getSpyXWiki().saveDocument(rights, xcontext);
        }
    }
}
