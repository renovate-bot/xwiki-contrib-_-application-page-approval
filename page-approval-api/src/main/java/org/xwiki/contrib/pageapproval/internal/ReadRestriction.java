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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReferenceSerializer;
import org.xwiki.user.CurrentUserReference;
import org.xwiki.user.UserReferenceResolver;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.objects.classes.GroupsClass;
import com.xpn.xwiki.objects.classes.LevelsClass;
import com.xpn.xwiki.objects.classes.UsersClass;

/**
 * Writes and lifts the read restriction of an unapproved page: one {@code XWiki.XWikiGlobalRights}
 * object in the page's {@code WebPreferences}, allowing view to the page's creator and approvers, so every other user
 * is refused view on the page and its children. The approval summary records the object's number and the subjects
 * written there.
 * <p>
 * The object at the recorded number is the restriction only when it allows {@code view} to at least one of the
 * recorded subjects and to no other. Anything else there is an admin's and is left untouched, whether the number was
 * typed into the summary by hand, reused by oldcore after an admin removed the restriction, or carried from another
 * page's {@code WebPreferences} by a copy or a move. The restriction's levels other than {@code view} are an admin's
 * too, added through the rights editor, and outlive it. Other rules in the same {@code WebPreferences} are never
 * touched.
 *
 * @version $Id$
 */
@Component(roles = ReadRestriction.class)
@Singleton
public class ReadRestriction
{
    private static final String LEVELS = "levels";

    private static final String VIEW = "view";

    private static final String GROUPS = "groups";

    private static final String USERS = "users";

    private static final String ALLOW = "allow";

    private static final String SEPARATOR = ",";

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private ApprovalWriteMarker writeMarker;

    @Inject
    @Named("compactwiki")
    private EntityReferenceSerializer<String> compactSerializer;

    @Inject
    private UserReferenceResolver<CurrentUserReference> currentUserResolver;

    @Inject
    private Logger logger;

    /**
     * Writes the restriction as a new rule, after lifting the leftover one a summary names.
     *
     * @param page a non-terminal page
     * @param creator the page's creator, admitted to view
     * @param approverRules the {@code Approvals} child's rules; the groups and users of its edit allow rules are
     *     admitted to view
     * @param leftover the restriction a summary names, to lift, or {@code null}
     * @return the restriction written, or {@code null} for a terminal page, which has no {@code WebPreferences} of its
     *     own
     * @throws Exception when the {@code WebPreferences} page cannot be read or saved
     */
    public Records.Restriction write(DocumentReference page, DocumentReference creator,
        List<Records.Rule> approverRules, Records.Restriction leftover) throws Exception
    {
        DocumentReference preferencesReference = ApprovalReferences.webPreferences(page);
        if (preferencesReference == null) {
            return null;
        }
        XWikiContext xcontext = this.contextProvider.get();
        XWikiDocument preferences = xcontext.getWiki().getDocument(preferencesReference, xcontext).clone();
        BaseObject leftoverRule = leftover == null ? null : restriction(preferences, leftover, preferencesReference);
        if (leftoverRule != null) {
            // Lifted, never rewritten in place: an admin may have granted its subjects more than view, and rewriting
            // it would hand that grant to the new subjects. A rule allowing view alone goes, and the caller stores
            // the new rule's number in the summary.
            liftView(preferences, leftoverRule, xcontext);
        }
        BaseObject rule = preferences.newXObject(ApprovalReferences.GLOBAL_RIGHTS_CLASS, xcontext);
        Set<String> groups = new LinkedHashSet<>();
        Set<String> users = new LinkedHashSet<>();
        if (creator != null) {
            users.add(this.compactSerializer.serialize(creator, preferencesReference));
        }
        for (Records.Rule approvers : approverRules) {
            if (approvers.isEditAllowNamingSomeone()) {
                groups.addAll(approvers.getGroups());
                users.addAll(approvers.getUsers());
            }
        }
        rule.set(LEVELS, VIEW, xcontext);
        rule.set(GROUPS, String.join(SEPARATOR, groups), xcontext);
        rule.set(USERS, String.join(SEPARATOR, users), xcontext);
        rule.set(ALLOW, "1", xcontext);
        save(preferences, "Approval read restriction", xcontext);
        return new Records.Restriction(rule.getNumber(), List.copyOf(groups), List.copyOf(users));
    }

    /**
     * Lifts the restriction a summary names: removes {@code view} from its levels, and the object once no level is
     * left.
     *
     * @param page a page
     * @param restriction the restriction the page's summary names, or {@code null}
     * @return the restriction the summary names afterwards: {@code null} once lifted, or when nothing is left to lift;
     *     the given one when the object at its number is not the restriction, so that a later approval tries again
     * @throws Exception when the {@code WebPreferences} page cannot be read or saved
     */
    public Records.Restriction remove(DocumentReference page, Records.Restriction restriction) throws Exception
    {
        DocumentReference preferencesReference = ApprovalReferences.webPreferences(page);
        if (restriction == null || preferencesReference == null) {
            return null;
        }
        XWikiContext xcontext = this.contextProvider.get();
        XWikiDocument preferences = xcontext.getWiki().getDocument(preferencesReference, xcontext).clone();
        if (preferences.isNew()) {
            // Nothing to lift, for instance after a move with children took the WebPreferences along.
            return null;
        }
        BaseObject rule = preferences.getXObject(ApprovalReferences.GLOBAL_RIGHTS_CLASS, restriction.getNumber());
        if (rule == null || !isRestriction(rule, restriction)) {
            warnNotRestriction(rule, restriction, preferencesReference);
            // Nothing at the number is nothing left to lift: keeping the number would only let oldcore reuse it for
            // an admin's rule, which a later approval could then lift.
            return rule == null ? null : restriction;
        }
        liftView(preferences, rule, xcontext);
        save(preferences, "Lifted approval read restriction", xcontext);
        return null;
    }

    /**
     * @return the object at the restriction's number when it is the restriction, otherwise {@code null}, with a
     *     warning
     */
    private BaseObject restriction(XWikiDocument preferences, Records.Restriction restriction,
        DocumentReference preferencesReference)
    {
        BaseObject rule = preferences.getXObject(ApprovalReferences.GLOBAL_RIGHTS_CLASS, restriction.getNumber());
        if (rule != null && isRestriction(rule, restriction)) {
            return rule;
        }
        warnNotRestriction(rule, restriction, preferencesReference);
        return null;
    }

    private void warnNotRestriction(BaseObject rule, Records.Restriction restriction,
        DocumentReference preferencesReference)
    {
        this.logger.warn("Object [{}] of [{}] is not an approval read restriction{}; it is left untouched.",
            restriction.getNumber(), preferencesReference, rule == null ? " (none)" : "");
    }

    /**
     * @return whether the rule allows view to at least one of the subjects written there and to no other; the names
     *     are compared as written, since the rights editor rewrites the ones it keeps in the same compact form
     */
    private boolean isRestriction(BaseObject rule, Records.Restriction restriction)
    {
        if (rule.getIntValue(ALLOW) != 1) {
            return false;
        }
        List<String> levels = levels(rule);
        List<String> groups = GroupsClass.getListFromString(rule.getStringValue(GROUPS));
        List<String> users = UsersClass.getListFromString(rule.getStringValue(USERS));
        if (!levels.contains(VIEW) || groups.isEmpty() && users.isEmpty()) {
            return false;
        }
        return restriction.getGroups().containsAll(groups) && restriction.getUsers().containsAll(users);
    }

    private static List<String> levels(BaseObject rule)
    {
        return LevelsClass.getListFromString(rule.getStringValue(LEVELS));
    }

    /**
     * Removes {@code view} from the rule's levels, and the rule once no level is left; the caller saves.
     */
    private static void liftView(XWikiDocument preferences, BaseObject rule, XWikiContext xcontext)
        throws XWikiException
    {
        List<String> levels = new ArrayList<>(levels(rule));
        levels.removeIf(VIEW::equals);
        if (levels.isEmpty()) {
            preferences.removeXObject(rule);
        } else {
            rule.set(LEVELS, String.join(SEPARATOR, levels), xcontext);
        }
    }

    private void save(XWikiDocument preferences, String comment, XWikiContext xcontext) throws Exception
    {
        // XWiki grants delete to a page's creator over any page-level rule, so the creator is superadmin, who holds
        // every right already: a contributor cannot delete the page holding their own read
        // restriction. The creator only, never an author: superadmin has programming right, and the authors set
        // below decide the rights the page's code runs with.
        if (!ApprovalReferences.isSuperadmin(preferences.getCreatorReference())) {
            preferences.setCreatorReference(ApprovalReferences.superadmin(preferences.getDocumentReference()));
        }
        if (preferences.isNew()) {
            preferences.setHidden(true);
            preferences.setContentAuthorReference(xcontext.getUserReference());
            preferences.setAuthorReference(xcontext.getUserReference());
        } else {
            // An existing page keeps its effective metadata author, whose rights its object code runs with.
            preferences.getAuthors()
                .setOriginalMetadataAuthor(this.currentUserResolver.resolve(CurrentUserReference.INSTANCE));
        }
        this.writeMarker.run(() -> {
            xcontext.getWiki().saveDocument(preferences, comment, xcontext);
            return null;
        });
    }
}
