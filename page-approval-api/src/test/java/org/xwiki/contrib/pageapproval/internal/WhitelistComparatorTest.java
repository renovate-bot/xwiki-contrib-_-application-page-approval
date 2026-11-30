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

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.apache.commons.lang3.LocaleUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.rendering.syntax.Syntax;
import org.xwiki.test.LogLevel;
import org.xwiki.test.annotation.AllComponents;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;

import com.xpn.xwiki.doc.XWikiAttachment;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/**
 * Runs the fixtures of {@code whitelist.yaml} against {@link WhitelistComparator}, on real {@link XWikiDocument}
 * instances: each fixture's {@code next} version is a clone of {@code previous} with the listed changes.
 *
 * @version $Id$
 */
@OldcoreTest
@AllComponents
class WhitelistComparatorTest
{
    private static final FixtureLoader FIXTURES = FixtureLoader.load("whitelist.yaml");

    private static final String WIKI = "xwiki";

    private static final DocumentReference FICHE =
        new DocumentReference(WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private WhitelistComparator comparator;

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    static Stream<Arguments> isWhitelistedSave()
    {
        return FIXTURES.arguments("isWhitelistedSave");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("isWhitelistedSave")
    @SuppressWarnings("unchecked")
    void isWhitelistedSave(String id, Map<String, Object> fixture) throws Exception
    {
        XWikiDocument previous = new XWikiDocument(FICHE);
        applyFields(previous, (Map<String, Object>) FIXTURES.input(fixture, "previous"));
        XWikiDocument next = previous.clone();
        applyFields(next, (Map<String, Object>) FIXTURES.input(fixture, "next"));

        boolean whitelisted =
            this.comparator.isWhitelisted(previous, next, references((List<String>) FIXTURES.input(fixture,
                "whitelist")));

        assertEquals(FixtureLoader.expected(fixture).get("whitelisted"), whitelisted);
    }

    @Test
    void rightsObjectsStayChangesEvenWhenListed() throws Exception
    {
        XWikiDocument previous = new XWikiDocument(FICHE);
        previous.setContent("Fiche body");
        XWikiDocument next = previous.clone();
        BaseObject rule = new BaseObject();
        rule.setXClassReference(new DocumentReference(WIKI, "XWiki", "XWikiRights"));
        next.setXObject(0, rule);
        rule.setStringValue("levels", "view");

        assertFalse(this.comparator.isWhitelisted(previous, next, references(List.of("XWiki.XWikiRights"))));
    }

    @Test
    void globalRightsObjectsStayChangesEvenWhenListed() throws Exception
    {
        XWikiDocument previous = new XWikiDocument(FICHE);
        XWikiDocument next = previous.clone();
        BaseObject rule = new BaseObject();
        rule.setXClassReference(new DocumentReference(WIKI, "XWiki", "XWikiGlobalRights"));
        next.setXObject(0, rule);
        rule.setStringValue("levels", "view");

        assertFalse(this.comparator.isWhitelisted(previous, next, references(List.of("XWiki.XWikiGlobalRights"))));
    }

    @Test
    void comparisonLeavesTheComparedDocumentsUnchanged() throws Exception
    {
        XWikiDocument previous = new XWikiDocument(FICHE);
        previous.setContent("Fiche body");
        previous.setHidden(false);
        previous.setAuthorReference(user("XWiki.Alice"));
        addObject(previous, "XWiki.XWikiComments", "previous-comment");
        addObject(previous, "Demandes.Code.FicheClass", "previous-fiche");
        XWikiDocument next = previous.clone();
        next.setHidden(true);
        next.setAuthorReference(user("XWiki.Bob"));
        next.setVersion("1.3");
        addObject(next, "XWiki.XWikiComments", "next-comment");
        String previousBefore = previous.toXML(true, false, false, false, this.oldcore.getXWikiContext());
        String nextBefore = next.toXML(true, false, false, false, this.oldcore.getXWikiContext());

        this.comparator.isWhitelisted(previous, next, references(List.of("XWiki.XWikiComments")));

        // Serializations name no field, so this also covers any normalization added later.
        assertEquals(previousBefore, previous.toXML(true, false, false, false, this.oldcore.getXWikiContext()));
        assertEquals(nextBefore, next.toXML(true, false, false, false, this.oldcore.getXWikiContext()));
    }

    @Test
    void failureIsNotWhitelisted() throws Exception
    {
        XWikiDocument previous = spy(new XWikiDocument(FICHE));
        doThrow(new IllegalStateException("broken clone")).when(previous).clone();

        assertFalse(this.comparator.isWhitelisted(previous, new XWikiDocument(FICHE), Set.of()));
        assertEquals("Failed to compare versions [1.1] and [1.1] of [xwiki:Demandes.Fiche1.WebHome]; the later one is"
            + " not whitelisted.", this.logCapture.getMessage(0));
    }

    private void addObject(XWikiDocument document, String className, String guid)
    {
        BaseObject object = new BaseObject();
        object.setXClassReference(user(className));
        document.addXObject(object);
        object.setGuid(guid);
        object.setStringValue("text", guid);
    }

    private Set<DocumentReference> references(List<String> classes)
    {
        Set<DocumentReference> references = new LinkedHashSet<>();
        for (String name : classes) {
            int dot = name.lastIndexOf('.');
            references.add(new DocumentReference(WIKI, List.of(name.substring(0, dot).split("\\.")),
                name.substring(dot + 1)));
        }
        return references;
    }

    private DocumentReference user(Object name)
    {
        return references(List.of(name.toString())).iterator().next();
    }

    /**
     * Applies a fixture's document description: fields, attachments and object changes.
     */
    @SuppressWarnings("unchecked")
    private void applyFields(XWikiDocument document, Map<String, Object> fields) throws Exception
    {
        for (Map.Entry<String, Object> field : fields.entrySet()) {
            Object value = field.getValue();
            switch (field.getKey()) {
                case "content":
                    document.setContent((String) value);
                    break;
                case "title":
                    document.setTitle((String) value);
                    break;
                case "parent":
                    document.setParentReference(
                        "".equals(value) ? null : user(value).getLocalDocumentReference());
                    break;
                case "syntax":
                    document.setSyntax(Syntax.valueOf((String) value));
                    break;
                case "defaultLocale":
                    document.setDefaultLocale(LocaleUtils.toLocale((String) value));
                    break;
                case "requiredRights":
                    applyRequiredRights(document, (List<String>) value);
                    break;
                case "hidden":
                    document.setHidden((Boolean) value);
                    break;
                case "author":
                    document.setAuthorReference(user(value));
                    break;
                case "contentAuthor":
                    document.setContentAuthorReference(user(value));
                    break;
                case "version":
                    document.setVersion((String) value);
                    break;
                case "date":
                    document.setDate(FixtureLoader.date(value));
                    break;
                case "comment":
                    document.setComment((String) value);
                    break;
                case "minorEdit":
                    document.setMinorEdit((Boolean) value);
                    break;
                case "attachments":
                    applyAttachments(document, (List<Map<String, Object>>) value);
                    break;
                case "objects":
                case "objectsAdded":
                    for (Map<String, Object> object : (List<Map<String, Object>>) value) {
                        BaseObject created = new BaseObject();
                        created.setXClassReference(user(object.get("class")));
                        document.setXObject((Integer) object.get("number"), created);
                        setProperties(created, (Map<String, Object>) object.get("properties"));
                    }
                    break;
                case "objectsModified":
                    for (Map<String, Object> object : (List<Map<String, Object>>) value) {
                        BaseObject existing =
                            document.getXObject(user(object.get("class")), (Integer) object.get("number"));
                        setProperties(existing, (Map<String, Object>) object.get("properties"));
                    }
                    break;
                case "objectsRemoved":
                    for (Map<String, Object> object : (List<Map<String, Object>>) value) {
                        document.removeXObject(
                            document.getXObject(user(object.get("class")), (Integer) object.get("number")));
                    }
                    break;
                default:
                    throw new IllegalArgumentException("Unknown fixture field " + field.getKey());
            }
        }
    }

    private void applyRequiredRights(XWikiDocument document, List<String> rights)
    {
        // Required rights are an enforcement flag plus one XWiki.RequiredRightClass object per right.
        document.setEnforceRequiredRights(!rights.isEmpty());
        for (String right : rights) {
            BaseObject object = new BaseObject();
            object.setXClassReference(new DocumentReference(WIKI, "XWiki", "RequiredRightClass"));
            document.addXObject(object);
            object.setStringValue("level", right);
        }
    }

    private void applyAttachments(XWikiDocument document, List<Map<String, Object>> attachments)
    {
        for (XWikiAttachment existing : List.copyOf(document.getAttachmentList())) {
            boolean kept = attachments.stream().anyMatch(a -> a.get("name").equals(existing.getFilename())
                && a.get("revision").equals(existing.getVersion())
                && FixtureLoader.date(a.get("date")).equals(existing.getDate()));
            if (!kept) {
                document.removeAttachment(existing);
            }
        }
        for (Map<String, Object> spec : attachments) {
            if (document.getAttachment((String) spec.get("name")) == null) {
                XWikiAttachment attachment = new XWikiAttachment(document, (String) spec.get("name"));
                attachment.setVersion((String) spec.get("revision"));
                attachment.setDate(FixtureLoader.date(spec.get("date")));
                attachment.setLongSize(1024);
                document.setAttachment(attachment);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void setProperties(BaseObject object, Map<String, Object> properties)
    {
        for (Map.Entry<String, Object> property : properties.entrySet()) {
            Object value = property.getValue();
            if (value instanceof List) {
                object.setStringListValue(property.getKey(), (List<String>) value);
            } else if (value instanceof Integer) {
                object.setIntValue(property.getKey(), (Integer) value);
            } else if (value instanceof Double) {
                object.setFloatValue(property.getKey(), ((Double) value).floatValue());
            } else {
                object.setStringValue(property.getKey(), String.valueOf(value));
            }
        }
    }
}
