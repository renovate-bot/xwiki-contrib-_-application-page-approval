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

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.LocalDocumentReference;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;

/**
 * Tells whether every difference between two consecutive versions of a page is whitelisted.
 * <p>
 * The two versions are compared as XWiki serializes them, without attachment content and without history, after the
 * fields every save sets (version, date, content update date, save comment, minor-edit flag), the author fields and
 * the hidden flag have been copied from the previous version, object GUIDs made deterministic, and the objects of
 * whitelisted classes removed, all on clones. Comparing the serializations fails closed by construction: a document
 * field XWiki adds later is serialized, so it counts as a change, where a list of compared fields would silently
 * whitelist it.
 * Attachments are compared by their metadata (name, version, date, size), never by their content, which would load
 * it.
 *
 * @version $Id$
 */
@Component(roles = WhitelistComparator.class)
@Singleton
public class WhitelistComparator
{
    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private Logger logger;

    /**
     * @param previous the version just before the saved one
     * @param next the saved version
     * @param whitelist the whitelisted classes; rights objects never count as whitelisted, whatever the list holds
     * @return whether every difference is whitelisted; {@code false} when the comparison fails, so a failure leaves a
     *     range short rather than extending it (failing closed)
     */
    public boolean isWhitelisted(XWikiDocument previous, XWikiDocument next, Set<DocumentReference> whitelist)
    {
        try {
            XWikiDocument before = previous.clone();
            XWikiDocument after = next.clone();
            ignoreSaveFields(before, after);
            ignoreObjectIdentifiers(before);
            ignoreObjectIdentifiers(after);
            Set<LocalDocumentReference> ignoredClasses = new HashSet<>();
            for (DocumentReference whitelisted : whitelist) {
                LocalDocumentReference local = whitelisted.getLocalDocumentReference();
                if (!isRightsClass(local)) {
                    ignoredClasses.add(local);
                }
            }
            removeObjects(before, ignoredClasses);
            removeObjects(after, ignoredClasses);
            XWikiContext xcontext = this.contextProvider.get();
            return serialize(before, xcontext).equals(serialize(after, xcontext));
        } catch (Exception e) {
            // Any failure, not only a serialization one, leaves the range short (failing closed).
            this.logger.warn("Failed to compare versions [{}] and [{}] of [{}]; the later one is not whitelisted.",
                previous.getVersion(), next.getVersion(), next.getDocumentReference(), e);
            return false;
        }
    }

    /**
     * Removes the objects of the given classes, matched by local reference, since oldcore keys a page's objects in the
     * page's own wiki whatever wiki a list entry names.
     */
    private void removeObjects(XWikiDocument document, Set<LocalDocumentReference> classes)
    {
        for (DocumentReference classReference : List.copyOf(document.getXObjects().keySet())) {
            if (classes.contains(classReference.getLocalDocumentReference())) {
                document.removeXObjects(classReference);
            }
        }
    }

    /**
     * Copies onto the later clone what a save sets, and what the whitelist comparison ignores.
     */
    private void ignoreSaveFields(XWikiDocument before, XWikiDocument after)
    {
        after.setVersion(before.getVersion());
        after.setDate(before.getDate());
        // Moves only with the content, which is compared.
        after.setContentUpdateDate(before.getContentUpdateDate());
        after.setComment(before.getComment());
        after.setMinorEdit(before.isMinorEdit());
        after.getAuthors().copyAuthors(before.getAuthors());
        after.setHidden(before.isHidden());
    }

    /**
     * An object's GUID identifies it and is not page data. An object that has none gets one generated when it is first
     * read, and each clone generates its own, so two serializations of the same unchanged object would not match. Each
     * object of the clone gets a GUID made of its class and number instead.
     */
    private void ignoreObjectIdentifiers(XWikiDocument document)
    {
        for (List<BaseObject> objects : document.getXObjects().values()) {
            for (BaseObject object : objects) {
                if (object != null) {
                    object.setGuid(object.getXClassReference() + "/" + object.getNumber());
                }
            }
        }
    }

    private boolean isRightsClass(LocalDocumentReference classReference)
    {
        return classReference.equals(ApprovalReferences.RIGHTS_CLASS)
            || classReference.equals(ApprovalReferences.GLOBAL_RIGHTS_CLASS);
    }

    private String serialize(XWikiDocument document, XWikiContext xcontext) throws XWikiException
    {
        // Objects, no rendering, no attachment content, no history.
        return document.toXML(true, false, false, false, xcontext);
    }
}
