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
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.apache.commons.lang3.StringUtils;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.EntityReferenceSerializer;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.objects.BaseProperty;

/**
 * Maps {@link Records} to and from the objects of an {@code Approvals} child: {@code ApprovalEventClass},
 * {@code ApprovalSummaryClass} and {@code XWiki.XWikiRights}. Values are set through the
 * objects' classes, so they are stored with the types the XAR declares.
 *
 * @version $Id$
 */
@Component(roles = RecordsMapper.class)
@Singleton
public class RecordsMapper
{
    private static final String ACTION = "action";

    private static final String VERSION_NUMBER = "versionNumber";

    private static final String VERSION_DATE = "versionDate";

    private static final String TO_VERSION = "toVersion";

    private static final String USER = "user";

    private static final String DATE = "date";

    private static final String COMMENT = "comment";

    private static final String APPROVED = "approved";

    private static final String CANDIDATE_VERSION = "candidateVersion";

    private static final String ARCHIVED = "archived";

    private static final String RESTRICTION_OBJECT = "restrictionObject";

    private static final String RESTRICTION_GROUPS = "restrictionGroups";

    private static final String RESTRICTION_USERS = "restrictionUsers";

    private static final String LEVELS = "levels";

    private static final String GROUPS = "groups";

    private static final String USERS = "users";

    private static final String ALLOW = "allow";

    private static final String LIST_SEPARATOR = ",";

    @Inject
    @Named("current")
    private DocumentReferenceResolver<String> referenceResolver;

    @Inject
    @Named("compactwiki")
    private EntityReferenceSerializer<String> compactSerializer;

    /**
     * @param child an existing {@code Approvals} child
     * @return the records it holds
     */
    public Records read(XWikiDocument child)
    {
        List<ApprovalEvent> events = new ArrayList<>();
        for (BaseObject object : child.getXObjects(ApprovalReferences.EVENT_CLASS)) {
            if (object != null) {
                events.add(readEvent(object, child.getDocumentReference()));
            }
        }
        List<Records.Rule> rules = new ArrayList<>();
        for (BaseObject object : child.getXObjects(ApprovalReferences.RIGHTS_CLASS)) {
            if (object != null) {
                rules.add(new Records.Rule(split(object.getStringValue(LEVELS), ",| "),
                    split(object.getStringValue(GROUPS), LIST_SEPARATOR),
                    split(object.getStringValue(USERS), LIST_SEPARATOR), object.getIntValue(ALLOW) == 1));
            }
        }
        return new Records(true, events, readSummary(child.getXObject(ApprovalReferences.SUMMARY_CLASS)), rules,
            child.isHidden());
    }

    private ApprovalEvent readEvent(BaseObject object, DocumentReference child)
    {
        String user = object.getStringValue(USER);
        return ApprovalEvent.builder(ApprovalAction.fromValue(object.getStringValue(ACTION)))
            .number(object.getNumber())
            .version(StringUtils.trimToNull(object.getStringValue(VERSION_NUMBER)), object.getDateValue(VERSION_DATE))
            .toVersion(StringUtils.trimToNull(object.getStringValue(TO_VERSION)))
            .user(StringUtils.isBlank(user) ? null : this.referenceResolver.resolve(user, child))
            .date(object.getDateValue(DATE)).comment(StringUtils.trimToNull(object.getStringValue(COMMENT))).build();
    }

    private Records.Summary readSummary(BaseObject summary)
    {
        if (summary == null) {
            return Records.Summary.EMPTY;
        }
        return new Records.Summary(summary.getIntValue(APPROVED) == 1,
            StringUtils.trimToNull(summary.getStringValue(CANDIDATE_VERSION)), summary.getIntValue(ARCHIVED) == 1,
            readRestriction(summary));
    }

    private Records.Restriction readRestriction(BaseObject summary)
    {
        // 0 is a valid object number, so a missing value must not read as 0.
        BaseProperty<?> stored = (BaseProperty<?>) summary.safeget(RESTRICTION_OBJECT);
        if (stored == null || stored.getValue() == null) {
            return null;
        }
        return new Records.Restriction(summary.getIntValue(RESTRICTION_OBJECT),
            split(summary.getStringValue(RESTRICTION_GROUPS), LIST_SEPARATOR),
            split(summary.getStringValue(RESTRICTION_USERS), LIST_SEPARATOR));
    }

    /**
     * Writes records onto a child: events by object number (new ones appended), the summary with its derived fields
     * computed from the events as stored, the rules when they changed, and the hidden flag.
     *
     * @param child the child, a clone to save afterwards
     * @param current the records as loaded
     * @param next the records to write
     * @param history the page's history, for the summary's derived fields
     * @param xcontext the context
     * @throws XWikiException when a value cannot be set
     */
    public void write(XWikiDocument child, Records current, Records next, List<VersionInfo> history,
        XWikiContext xcontext) throws XWikiException
    {
        writeEvents(child, next.getEvents(), xcontext);
        // Derived from the events as stored: a new event has its object number, its place in the write order, only
        // once written.
        List<ApprovalEvent> stored = read(child).getEvents();
        ApprovalState state = ApprovalStateCalculator.compute(history, stored);
        writeSummary(child, next.getSummary().derivedFrom(state), xcontext);
        if (!next.getRules().equals(current.getRules())) {
            child.removeXObjects(ApprovalReferences.RIGHTS_CLASS);
            for (Records.Rule rule : next.getRules()) {
                BaseObject object = child.newXObject(ApprovalReferences.RIGHTS_CLASS, xcontext);
                object.set(LEVELS, String.join(LIST_SEPARATOR, rule.getLevels()), xcontext);
                object.set(GROUPS, String.join(LIST_SEPARATOR, rule.getGroups()), xcontext);
                object.set(USERS, String.join(LIST_SEPARATOR, rule.getUsers()), xcontext);
                object.set(ALLOW, rule.isAllow() ? "1" : "0", xcontext);
            }
        }
        child.setHidden(next.isHidden());
    }

    private void writeEvents(XWikiDocument child, List<ApprovalEvent> events, XWikiContext xcontext)
        throws XWikiException
    {
        Map<Integer, BaseObject> stored = new HashMap<>();
        for (BaseObject object : child.getXObjects(ApprovalReferences.EVENT_CLASS)) {
            if (object != null) {
                stored.put(object.getNumber(), object);
            }
        }
        Set<Integer> kept = new HashSet<>();
        for (ApprovalEvent event : events) {
            BaseObject object = stored.get(event.getNumber());
            boolean appended = event.getNumber() < 0 || object == null;
            if (appended) {
                // Appended: its object number, given by its position, records the write order.
                object = child.newXObject(ApprovalReferences.EVENT_CLASS, xcontext);
            }
            // A stored event is written back only when the change altered it. Reading one is lossy (an action this
            // version does not know reads as none, a comment and versions are trimmed, a user is resolved), so writing
            // it back unchanged would erase what was stored, such as a later version's action.
            if (appended || !readEvent(object, child.getDocumentReference()).equals(event)) {
                writeEvent(object, event, child.getDocumentReference(), xcontext);
            }
            kept.add(object.getNumber());
        }
        for (Map.Entry<Integer, BaseObject> entry : stored.entrySet()) {
            if (!kept.contains(entry.getKey())) {
                child.removeXObject(entry.getValue());
            }
        }
    }

    private void writeEvent(BaseObject object, ApprovalEvent event, DocumentReference child, XWikiContext xcontext)
        throws XWikiException
    {
        object.set(ACTION, event.getAction() == null ? "" : event.getAction().getValue(), xcontext);
        object.set(VERSION_NUMBER, StringUtils.defaultString(event.getVersionNumber()), xcontext);
        setDate(object, VERSION_DATE, event.getVersionDate(), xcontext);
        object.set(TO_VERSION, StringUtils.defaultString(event.getToVersion()), xcontext);
        object.set(USER, event.getUser() == null ? "" : this.compactSerializer.serialize(event.getUser(), child),
            xcontext);
        setDate(object, DATE, event.getDate(), xcontext);
        object.set(COMMENT, StringUtils.defaultString(event.getComment()), xcontext);
    }

    private void writeSummary(XWikiDocument child, Records.Summary summary, XWikiContext xcontext)
        throws XWikiException
    {
        BaseObject object = child.getXObject(ApprovalReferences.SUMMARY_CLASS);
        if (object == null) {
            object = child.newXObject(ApprovalReferences.SUMMARY_CLASS, xcontext);
        }
        object.set(APPROVED, summary.isApproved() ? 1 : 0, xcontext);
        object.set(CANDIDATE_VERSION, StringUtils.defaultString(summary.getCandidateVersion()), xcontext);
        object.set(ARCHIVED, summary.isArchived() ? 1 : 0, xcontext);
        Records.Restriction restriction = summary.getRestriction();
        if (restriction == null) {
            clear(object, RESTRICTION_OBJECT);
        } else {
            object.set(RESTRICTION_OBJECT, restriction.getNumber(), xcontext);
        }
        // Emptied rather than cleared: a string property reads an empty value for null.
        object.set(RESTRICTION_GROUPS,
            restriction == null ? "" : String.join(LIST_SEPARATOR, restriction.getGroups()), xcontext);
        object.set(RESTRICTION_USERS,
            restriction == null ? "" : String.join(LIST_SEPARATOR, restriction.getUsers()), xcontext);
    }

    private void setDate(BaseObject object, String property, Date date, XWikiContext xcontext)
        throws XWikiException
    {
        if (date == null) {
            clear(object, property);
        } else {
            object.set(property, date, xcontext);
        }
    }

    /**
     * Clears a stored value by setting it to null, which reads as unset. Removing the field instead makes the store
     * delete a property instance its session already holds, and the save fails (Hibernate's
     * {@code NonUniqueObjectException}, observed on XWiki 17.10.4 when an approval cleared the restriction number).
     */
    private static void clear(BaseObject object, String property)
    {
        BaseProperty<?> stored = (BaseProperty<?>) object.safeget(property);
        if (stored != null) {
            stored.setValue(null);
        }
    }

    private static List<String> split(String value, String separators)
    {
        return Arrays.asList(StringUtils.split(StringUtils.defaultString(value), separators));
    }
}
