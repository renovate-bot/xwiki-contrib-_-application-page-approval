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
import java.util.Locale;

import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.LocalDocumentReference;

import com.xpn.xwiki.user.api.XWikiRightService;

/**
 * The references of the classes and pages the extension reads and writes, relative to the current wiki. Every
 * component takes them from here, so that a page or class name is declared once.
 *
 * @version $Id$
 */
public final class ApprovalReferences
{
    /**
     * The approval events of a page.
     */
    public static final LocalDocumentReference EVENT_CLASS = approval("ApprovalEventClass");

    /**
     * The approval summary of a page.
     */
    public static final LocalDocumentReference SUMMARY_CLASS = approval("ApprovalSummaryClass");

    /**
     * A custom approvers resolver.
     */
    public static final LocalDocumentReference RESOLVER_CLASS = approval("ApproversResolverClass");

    /**
     * The wiki-level settings.
     */
    public static final LocalDocumentReference CONFIGURATION_CLASS = approval("ApprovalConfigurationClass");

    /**
     * The page holding the settings object and the resolver objects.
     */
    public static final LocalDocumentReference CONFIGURATION_PAGE = approval("ApprovalConfiguration");

    /**
     * The class list the initialization job last ran with.
     */
    public static final LocalDocumentReference INITIALIZATION_JOB_CLASS = approval("InitializationJobClass");

    /**
     * The page of the initialization job, which holds its recorded class list.
     */
    public static final LocalDocumentReference INITIALIZATION_JOB_PAGE = approval("InitializationJob");

    /**
     * The group with no members named by an edit rule when no approvers group could be computed.
     */
    public static final LocalDocumentReference NO_APPROVERS_GROUP = approval("NoApprovers");

    /**
     * Page-level rights.
     */
    public static final LocalDocumentReference RIGHTS_CLASS = xwiki("XWikiRights");

    /**
     * Space-level rights, as stored in a {@code WebPreferences} page.
     */
    public static final LocalDocumentReference GLOBAL_RIGHTS_CLASS = xwiki("XWikiGlobalRights");

    /**
     * The wiki administrators group.
     */
    public static final LocalDocumentReference ADMIN_GROUP = xwiki("XWikiAdminGroup");

    /**
     * The group of all registered users, named by the {@code Approvals} child's delete denial.
     */
    public static final LocalDocumentReference ALL_GROUP = xwiki("XWikiAllGroup");

    /**
     * Group membership; a page carrying an object of it is a group.
     */
    public static final LocalDocumentReference GROUPS_CLASS = xwiki("XWikiGroups");

    /**
     * The classes whose changes are always whitelisted: comments, tags and average ratings stored as
     * objects.
     */
    public static final List<LocalDocumentReference> DEFAULT_WHITELIST =
        List.of(xwiki("XWikiComments"), xwiki("TagClass"), xwiki("AverageRatingsClass"));

    // Compile-time constants, inlined where used, so the references above can be computed from them although they
    // are declared later.
    private static final String XWIKI_SPACE = "XWiki";

    private static final String APPROVAL_SPACE = "PageApproval";

    private static final String HOME_PAGE = "WebHome";

    private ApprovalReferences()
    {
    }

    /**
     * @param reference a page reference, possibly naming a translation
     * @return the same page without locale: approval applies to a page's default-locale document only, and
     *     a reference with a locale would otherwise read the translation and take its own lock
     */
    public static DocumentReference withoutLocale(DocumentReference reference)
    {
        return reference == null || reference.getLocale() == null ? reference
            : new DocumentReference(reference, (Locale) null);
    }

    /**
     * @param page a page
     * @return the child page holding its approval records ({@code <space>.Approvals} for {@code <space>.WebHome}), or
     *     {@code null} for a terminal page, which has no child: such a page has no records and is never
     *     under approval
     */
    public static DocumentReference child(DocumentReference page)
    {
        return HOME_PAGE.equals(page.getName()) ? new DocumentReference("Approvals", page.getLastSpaceReference())
            : null;
    }

    /**
     * @param page a page
     * @return the {@code WebPreferences} holding its read restriction, or {@code null} for a terminal
     *     page, which has none of its own
     */
    public static DocumentReference webPreferences(DocumentReference page)
    {
        return HOME_PAGE.equals(page.getName())
            ? new DocumentReference("WebPreferences", page.getLastSpaceReference()) : null;
    }

    /**
     * The creator of the pages the extension writes, its records pages and the {@code WebPreferences} pages holding a
     * read restriction. XWiki grants delete to a page's creator, and a page-level denial does
     * not override it (checked on XWiki 17.10.4). Superadmin holds every right already, so with superadmin as creator
     * admins remain the only users who may delete those pages. XWiki gives its own mandatory pages the same creator
     * ({@code AbstractMandatoryDocumentInitializer}, 17.10.9 sources). Never use it as an author: the authors decide
     * the rights a page's code runs with, and superadmin has programming right.
     *
     * @param page the page being written
     * @return superadmin, in the page's wiki
     */
    public static DocumentReference superadmin(DocumentReference page)
    {
        return new DocumentReference(page.getWikiReference().getName(), XWIKI_SPACE,
            XWikiRightService.SUPERADMIN_USER);
    }

    /**
     * @param user a page's creator, or {@code null}
     * @return whether it is superadmin, the creator the pages the extension writes must have ({@link #superadmin})
     */
    public static boolean isSuperadmin(DocumentReference user)
    {
        return user != null && XWikiRightService.SUPERADMIN_USER.equals(user.getName())
            && XWIKI_SPACE.equals(user.getLastSpaceReference().getName());
    }

    private static LocalDocumentReference approval(String name)
    {
        return new LocalDocumentReference(List.of(XWIKI_SPACE, APPROVAL_SPACE), name);
    }

    private static LocalDocumentReference xwiki(String name)
    {
        return new LocalDocumentReference(XWIKI_SPACE, name);
    }
}
