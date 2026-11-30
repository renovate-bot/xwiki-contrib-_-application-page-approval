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
import java.util.Objects;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.LogLevel;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.InjectMockComponents;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link ReadRestriction}.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
@ComponentList(ApprovalWriteMarker.class)
class ReadRestrictionTest
{
    private static final DocumentReference PAGE =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebHome");

    private static final DocumentReference PREFERENCES =
        new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "WebPreferences");

    private static final DocumentReference CREATOR = new DocumentReference(TestClasses.WIKI, "XWiki", "Alice");

    private static final DocumentReference SUPERADMIN = new DocumentReference(TestClasses.WIKI, "XWiki", "superadmin");

    private static final List<Records.Rule> APPROVERS = List.of(
        new Records.Rule(List.of("edit"), List.of("XWiki.Approvers"), List.of("XWiki.Carol"), true),
        new Records.Rule(List.of("delete"), List.of("XWiki.XWikiAllGroup"), List.of(), false));

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private ReadRestriction readRestriction;

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @BeforeEach
    void setUp() throws Exception
    {
        TestClasses.declare(this.oldcore);
    }

    @Test
    void writesAViewRuleForTheCreatorAndTheApprovers() throws Exception
    {
        this.oldcore.getXWikiContext().setUserReference(CREATOR);

        Records.Restriction restriction = this.readRestriction.write(PAGE, CREATOR, APPROVERS, null);

        assertEquals(written(restriction.getNumber()), restriction, "the summary records the subjects written");
        BaseObject rule = rule(restriction.getNumber());
        assertEquals("view", rule.getStringValue("levels"));
        assertEquals("XWiki.Approvers", rule.getLargeStringValue("groups"));
        assertEquals("XWiki.Alice,XWiki.Carol", rule.getLargeStringValue("users"));
        assertEquals(1, rule.getIntValue("allow"));
        assertTrue(preferences().isHidden(), "a WebPreferences created for the restriction is hidden");
        assertEquals(SUPERADMIN, preferences().getCreatorReference(), "no contributor may delete it");
        assertEquals(CREATOR, preferences().getContentAuthorReference(), "superadmin is never its author");
    }

    @Test
    void anExistingWebPreferencesIsTakenFromItsCreator() throws Exception
    {
        XWikiDocument preferences = new XWikiDocument(PREFERENCES);
        preferences.setCreatorReference(CREATOR);
        this.oldcore.getSpyXWiki().saveDocument(preferences, this.oldcore.getXWikiContext());

        this.readRestriction.write(PAGE, CREATOR, APPROVERS, null);

        assertEquals(SUPERADMIN, preferences().getCreatorReference());
    }

    @Test
    void rewritesItsOwnLeftoverAndKeepsTheAdminsRule() throws Exception
    {
        int admin = addAdminRule();
        Records.Restriction leftover = this.readRestriction.write(PAGE,
            new DocumentReference(TestClasses.WIKI, "XWiki", "Old"), List.of(), null);

        Records.Restriction restriction = this.readRestriction.write(PAGE, CREATOR, APPROVERS, leftover);

        assertNull(rule(leftover.getNumber()), "the leftover restriction, allowing view alone, is lifted and gone");
        assertNotEquals(leftover.getNumber(), restriction.getNumber());
        assertEquals(written(restriction.getNumber()), restriction);
        assertEquals(2, preferences().getXObjects(ApprovalReferences.GLOBAL_RIGHTS_CLASS).stream()
            .filter(Objects::nonNull).count());
        BaseObject rule = rule(restriction.getNumber());
        assertEquals("XWiki.Alice,XWiki.Carol", rule.getLargeStringValue("users"), "the previous viewers are gone");
        assertEquals("XWiki.Approvers", rule.getLargeStringValue("groups"));
        assertAdminRuleUntouched(admin);
    }

    @Test
    void neverRewritesAnAdminsRuleItsNumberNames() throws Exception
    {
        int admin = addAdminRule();

        // Recorded subjects the admin's rule does not name.
        Records.Restriction restriction = this.readRestriction.write(PAGE, CREATOR, APPROVERS, written(admin));

        assertNotEquals(admin, restriction.getNumber());
        assertAdminRuleUntouched(admin);
        assertWarnings(1, "is not an approval read restriction; it is left untouched.");
    }

    @Test
    void removesItsOwnRuleOnly() throws Exception
    {
        int admin = addAdminRule();
        Records.Restriction restriction = this.readRestriction.write(PAGE, CREATOR, APPROVERS, null);

        assertNull(this.readRestriction.remove(PAGE, restriction));
        assertNull(rule(restriction.getNumber()));
        assertAdminRuleUntouched(admin);
    }

    @Test
    void neverRemovesAnAdminsRuleItsNumberNames() throws Exception
    {
        int admin = addAdminRule();

        assertEquals(written(admin), this.readRestriction.remove(PAGE, written(admin)),
            "the summary keeps naming it, so that a later approval tries again");

        assertAdminRuleUntouched(admin);
        assertWarnings(1, "is not an approval read restriction; it is left untouched.");
    }

    @Test
    void neverTouchesAnAdminsViewDenyRule() throws Exception
    {
        // A view-only rule that denies, explicitly or by a missing allow value (read as a deny), is an admin's, even
        // when it names only the subjects written.
        int deny = addRule("view", "0");
        int implicitDeny = addRule("view", null);

        for (int number : List.of(deny, implicitDeny)) {
            Records.Restriction guest = new Records.Restriction(number, List.of(), List.of("XWiki.XWikiGuest"));
            this.readRestriction.write(PAGE, CREATOR, APPROVERS, guest);
            this.readRestriction.remove(PAGE, guest);
        }

        for (int number : List.of(deny, implicitDeny)) {
            BaseObject rule = rule(number);
            assertNotNull(rule, "rule " + number + " kept");
            assertEquals("view", rule.getStringValue("levels"));
            assertEquals("XWiki.XWikiGuest", rule.getLargeStringValue("users"));
            assertEquals(0, rule.getIntValue("allow"));
        }
        assertWarnings(4, "is not an approval read restriction; it is left untouched.");
    }

    @Test
    void terminalPageHasNoRestriction() throws Exception
    {
        DocumentReference terminal = new DocumentReference(TestClasses.WIKI, List.of("Demandes", "Fiche1"), "Notes");

        assertNull(this.readRestriction.write(terminal, CREATOR, APPROVERS, null));
        assertTrue(preferences().isNew(), "the fiche's WebPreferences is not touched");
    }

    @Test
    void liftingKeepsTheRightAnAdminAddedToTheRestriction() throws Exception
    {
        // The rights editor adds a right in place to a rule naming exactly the edited group in its groups field.
        Records.Restriction restriction = this.readRestriction.write(PAGE, CREATOR, APPROVERS, null);
        setOnRule(restriction.getNumber(), "levels", "view,comment");

        assertNull(this.readRestriction.remove(PAGE, restriction));

        BaseObject rule = rule(restriction.getNumber());
        assertNotNull(rule, "the admin's grant outlives the restriction");
        assertEquals("comment", rule.getStringValue("levels"), "view alone is lifted");
        assertEquals("XWiki.Approvers", rule.getLargeStringValue("groups"));
        assertEquals("XWiki.Alice,XWiki.Carol", rule.getLargeStringValue("users"));
        assertEquals(1, rule.getIntValue("allow"));
    }

    @Test
    void liftsARestrictionTheRightsEditorNarrowed() throws Exception
    {
        // The rights editor takes an edited subject out of a rule naming it among others.
        Records.Restriction restriction = this.readRestriction.write(PAGE, CREATOR, APPROVERS, null);
        setOnRule(restriction.getNumber(), "groups", "");
        setOnRule(restriction.getNumber(), "users", "XWiki.Alice");

        assertNull(this.readRestriction.remove(PAGE, restriction));

        assertNull(rule(restriction.getNumber()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "users|XWiki.Alice,XWiki.Carol,XWiki.Mallory",
        "groups|XWiki.Approvers,XWiki.Confidential" })
    void neverLiftsARuleNamingASubjectNotWritten(String field, String subjects) throws Exception
    {
        Records.Restriction restriction = this.readRestriction.write(PAGE, CREATOR, APPROVERS, null);
        setOnRule(restriction.getNumber(), field, subjects);

        assertEquals(restriction, this.readRestriction.remove(PAGE, restriction));

        BaseObject rule = rule(restriction.getNumber());
        assertNotNull(rule);
        assertEquals("view", rule.getStringValue("levels"));
        assertEquals(subjects, rule.getLargeStringValue(field));
        assertWarnings(1, "is not an approval read restriction; it is left untouched.");
    }

    @Test
    void neverLiftsARuleNamingNobody() throws Exception
    {
        Records.Restriction restriction = this.readRestriction.write(PAGE, CREATOR, APPROVERS, null);
        setOnRule(restriction.getNumber(), "groups", "");
        setOnRule(restriction.getNumber(), "users", "");

        assertEquals(restriction, this.readRestriction.remove(PAGE, restriction));

        assertNotNull(rule(restriction.getNumber()));
        assertWarnings(1, "is not an approval read restriction; it is left untouched.");
    }

    @Test
    void aSummaryWithoutSubjectsNamesNoRestriction() throws Exception
    {
        int number = this.readRestriction.write(PAGE, CREATOR, APPROVERS, null).getNumber();
        Records.Restriction withoutSubjects = new Records.Restriction(number, List.of(), List.of());

        assertEquals(withoutSubjects, this.readRestriction.remove(PAGE, withoutSubjects),
            "the summary keeps the number, so a later approval tries again");

        assertNotNull(rule(number));
        assertWarnings(1, "is not an approval read restriction; it is left untouched.");
    }

    @Test
    void rewritingARestrictionAnAdminExtendedKeepsTheGrantWithItsSubjects() throws Exception
    {
        Records.Restriction leftover = this.readRestriction.write(PAGE,
            new DocumentReference(TestClasses.WIKI, "XWiki", "Old"), List.of(), null);
        setOnRule(leftover.getNumber(), "levels", "view,comment");

        Records.Restriction restriction = this.readRestriction.write(PAGE, CREATOR, APPROVERS, leftover);

        assertNotEquals(leftover.getNumber(), restriction.getNumber());
        assertEquals(written(restriction.getNumber()), restriction);
        BaseObject former = rule(leftover.getNumber());
        assertEquals("comment", former.getStringValue("levels"));
        assertEquals("XWiki.Old", former.getLargeStringValue("users"), "the grant stays with its subjects");
        assertEquals("view", rule(restriction.getNumber()).getStringValue("levels"));
    }

    @Test
    void nothingAtTheNumberIsNothingLeftToLift() throws Exception
    {
        assertNull(this.readRestriction.remove(PAGE, written(5)), "no WebPreferences");
        assertEquals(0, this.logCapture.size(), "silently, as after a move with children");
        int admin = addAdminRule();

        assertNull(this.readRestriction.remove(PAGE, written(admin + 1)), "no object at the number");

        assertAdminRuleUntouched(admin);
        assertWarnings(1, "is not an approval read restriction (none); it is left untouched.");
    }

    /**
     * An admin's rule allowing view and edit to a group, saved in the same WebPreferences.
     */
    private int addAdminRule() throws Exception
    {
        XWikiDocument preferences = preferences().clone();
        BaseObject rule = preferences.newXObject(ApprovalReferences.GLOBAL_RIGHTS_CLASS,
            this.oldcore.getXWikiContext());
        rule.set("levels", "view,edit", this.oldcore.getXWikiContext());
        rule.set("groups", "XWiki.Confidential", this.oldcore.getXWikiContext());
        rule.set("allow", "1", this.oldcore.getXWikiContext());
        this.oldcore.getSpyXWiki().saveDocument(preferences, this.oldcore.getXWikiContext());
        return rule.getNumber();
    }

    private int addRule(String levels, String allow) throws Exception
    {
        XWikiDocument preferences = preferences().clone();
        BaseObject rule = preferences.newXObject(ApprovalReferences.GLOBAL_RIGHTS_CLASS,
            this.oldcore.getXWikiContext());
        rule.set("levels", levels, this.oldcore.getXWikiContext());
        rule.set("users", "XWiki.XWikiGuest", this.oldcore.getXWikiContext());
        if (allow != null) {
            rule.set("allow", allow, this.oldcore.getXWikiContext());
        }
        this.oldcore.getSpyXWiki().saveDocument(preferences, this.oldcore.getXWikiContext());
        return rule.getNumber();
    }

    private void assertAdminRuleUntouched(int number) throws Exception
    {
        BaseObject rule = preferences().getXObject(ApprovalReferences.GLOBAL_RIGHTS_CLASS, number);
        assertNotNull(rule);
        assertEquals("view,edit", rule.getStringValue("levels"));
        assertEquals("XWiki.Confidential", rule.getLargeStringValue("groups"));
    }

    private void setOnRule(int number, String field, String value) throws Exception
    {
        XWikiDocument preferences = preferences().clone();
        preferences.getXObject(ApprovalReferences.GLOBAL_RIGHTS_CLASS, number).set(field, value,
            this.oldcore.getXWikiContext());
        this.oldcore.getSpyXWiki().saveDocument(preferences, this.oldcore.getXWikiContext());
    }

    private void assertWarnings(int count, String text)
    {
        assertEquals(count, this.logCapture.size());
        for (int index = 0; index < count; index++) {
            assertTrue(this.logCapture.getMessage(index).endsWith(text), this.logCapture.getMessage(index));
        }
    }

    /**
     * @return the restriction written here for {@link #CREATOR} and {@link #APPROVERS}, as the summary records it
     */
    private static Records.Restriction written(int number)
    {
        return new Records.Restriction(number, List.of("XWiki.Approvers"), List.of("XWiki.Alice", "XWiki.Carol"));
    }

    private BaseObject rule(int number) throws Exception
    {
        return preferences().getXObject(ApprovalReferences.GLOBAL_RIGHTS_CLASS, number);
    }

    private XWikiDocument preferences() throws Exception
    {
        return this.oldcore.getSpyXWiki().getDocument(PREFERENCES, this.oldcore.getXWikiContext());
    }
}
