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

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.junit5.mockito.InjectMockComponents;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.objects.classes.BaseClass;
import com.xpn.xwiki.test.MockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.InjectMockitoOldcore;
import com.xpn.xwiki.test.junit5.mockito.OldcoreTest;
import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Unit tests for {@link ApprovalConfiguration}.
 *
 * @version $Id$
 */
@OldcoreTest
@ReferenceComponentList
class ApprovalConfigurationTest
{
    private static final String WIKI = "xwiki";

    private static final List<String> APPROVAL_SPACE = List.of("XWiki", "PageApproval");

    @InjectMockitoOldcore
    private MockitoOldcore oldcore;

    @InjectMockComponents
    private ApprovalConfiguration configuration;

    @Test
    void defaultsWithoutConfigurationPage()
    {
        assertNull(this.configuration.getDefaultApproversGroup());
        assertEquals(Set.of(), this.configuration.getWorkflowClasses());
        assertEquals(List.of(xwiki("XWikiComments"), xwiki("TagClass"), xwiki("AverageRatingsClass")),
            new ArrayList<>(this.configuration.getWhitelistedClasses()));
        assertEquals(Duration.ofSeconds(5), this.configuration.getResolverTimeout());
    }

    @Test
    void defaultsWithAnEmptySettingsObject() throws Exception
    {
        saveSettings(null, null, null, null);

        assertNull(this.configuration.getDefaultApproversGroup());
        assertEquals(Set.of(), this.configuration.getWorkflowClasses());
        assertEquals(3, this.configuration.getWhitelistedClasses().size());
        assertEquals(Duration.ofSeconds(5), this.configuration.getResolverTimeout());
    }

    @Test
    void anEmptiedWhitelistWhitelistsNothing() throws Exception
    {
        saveSettings(null, null, "", null);

        assertEquals(Set.of(), this.configuration.getWhitelistedClasses());
    }

    @Test
    void readsConfiguredValues() throws Exception
    {
        saveSettings("XWiki.Approvers", "Demandes.Code.FicheClass|Incidents.Code.FicheClass", "Custom.SeenByClass",
            "9");

        assertEquals(xwiki("Approvers"), this.configuration.getDefaultApproversGroup());
        assertEquals(List.of(new DocumentReference(WIKI, List.of("Demandes", "Code"), "FicheClass"),
            new DocumentReference(WIKI, List.of("Incidents", "Code"), "FicheClass")),
            new ArrayList<>(this.configuration.getWorkflowClasses()));
        // The list is the whole whitelist: the default classes are in it only while admins keep them.
        assertEquals(List.of(new DocumentReference(WIKI, "Custom", "SeenByClass")),
            new ArrayList<>(this.configuration.getWhitelistedClasses()));
        assertEquals(Duration.ofSeconds(9), this.configuration.getResolverTimeout());
    }

    @Test
    void relativeClassNamesResolveInTheConfigurationSpace() throws Exception
    {
        saveSettings(null, "LocalClass", null, null);

        assertEquals(List.of(new DocumentReference(WIKI, APPROVAL_SPACE, "LocalClass")),
            new ArrayList<>(this.configuration.getWorkflowClasses()));
    }

    @Test
    void classNamesMayContainSpacesAndCommas() throws Exception
    {
        saveSettings(null, "Base de connaissances.Code.Fiche, ClassA|Other.FicheClass", null, null);

        assertEquals(List.of(new DocumentReference(WIKI, List.of("Base de connaissances", "Code"), "Fiche, ClassA"),
            new DocumentReference(WIKI, "Other", "FicheClass")), new ArrayList<>(this.configuration.getWorkflowClasses()));
    }

    @Test
    void zeroTimeoutFallsBackToTheDefault() throws Exception
    {
        saveSettings(null, null, null, "0");

        assertEquals(ApprovalConfiguration.DEFAULT_RESOLVER_TIMEOUT, this.configuration.getResolverTimeout());
    }

    @Test
    void negativeTimeoutFallsBackToTheDefault() throws Exception
    {
        saveSettings(null, null, null, "-3");

        assertEquals(ApprovalConfiguration.DEFAULT_RESOLVER_TIMEOUT, this.configuration.getResolverTimeout());
    }

    @Test
    void readsResolversWithThePagesEffectiveMetadataAuthor() throws Exception
    {
        XWikiContext xcontext = this.oldcore.getXWikiContext();
        XWikiDocument classPage =
            new XWikiDocument(new DocumentReference(WIKI, APPROVAL_SPACE, "ApproversResolverClass"));
        BaseClass xclass = classPage.getXClass();
        xclass.addTextField("appliesToClass", "Applies to class", 60);
        xclass.addStaticListField("language", "Language", 1, false, false, "velocity|groovy", "select", "|");
        xclass.addTextAreaField("script", "Script", 60, 10);
        this.oldcore.getSpyXWiki().saveDocument(classPage, xcontext);
        DocumentReference pageReference = new DocumentReference(WIKI, APPROVAL_SPACE, "ApprovalConfiguration");
        XWikiDocument page = new XWikiDocument(pageReference);
        BaseObject blank = page.newXObject(ApprovalReferences.RESOLVER_CLASS, xcontext);
        set(blank, "script", "ignored");
        BaseObject resolver = page.newXObject(ApprovalReferences.RESOLVER_CLASS, xcontext);
        set(resolver, "appliesToClass", "Demandes.FicheClass");
        set(resolver, "language", "groovy");
        set(resolver, "script", "return docRef");
        page.setAuthorReference(xwiki("Admin"));
        page.setContentAuthorReference(xwiki("Someone"));
        this.oldcore.getSpyXWiki().saveDocument(page, xcontext);

        List<ResolverDefinition> resolvers = this.configuration.getResolvers();

        assertEquals(1, resolvers.size());
        assertEquals(new DocumentReference(WIKI, "Demandes", "FicheClass"), resolvers.get(0).getAppliesToClass());
        assertEquals("groovy", resolvers.get(0).getLanguage());
        assertEquals("return docRef", resolvers.get(0).getScript());
        assertEquals(xwiki("Admin"), resolvers.get(0).getAuthor());
        assertEquals(pageReference, resolvers.get(0).getSource());
    }

    /**
     * Saves the configuration class as the XAR declares it, then the configuration page with one settings object
     * holding the given values (null leaves a property unset).
     */
    private void saveSettings(String group, String workflowClasses, String whitelisted, String timeout)
        throws Exception
    {
        XWikiContext xcontext = this.oldcore.getXWikiContext();
        XWikiDocument classPage =
            new XWikiDocument(new DocumentReference(WIKI, APPROVAL_SPACE, "ApprovalConfigurationClass"));
        BaseClass xclass = classPage.getXClass();
        xclass.addGroupsField("defaultApproversGroup", "Default approvers group");
        xclass.addStaticListField("workflowClasses", "Workflow classes", 60, true, true, "", "input", "|");
        xclass.addStaticListField("whitelistedClasses", "Whitelisted classes", 60, true, true, "", "input", "|");
        xclass.addNumberField("resolverTimeout", "Resolver timeout", 5, "integer");
        this.oldcore.getSpyXWiki().saveDocument(classPage, xcontext);

        XWikiDocument page = new XWikiDocument(new DocumentReference(WIKI, APPROVAL_SPACE, "ApprovalConfiguration"));
        BaseObject settings = page.newXObject(ApprovalReferences.CONFIGURATION_CLASS, xcontext);
        set(settings, "defaultApproversGroup", group);
        set(settings, "workflowClasses", workflowClasses);
        set(settings, "whitelistedClasses", whitelisted);
        set(settings, "resolverTimeout", timeout);
        this.oldcore.getSpyXWiki().saveDocument(page, xcontext);
    }

    private void set(BaseObject object, String property, String value) throws XWikiException
    {
        if (value != null) {
            object.set(property, value, this.oldcore.getXWikiContext());
        }
    }

    private DocumentReference xwiki(String name)
    {
        return new DocumentReference(WIKI, "XWiki", name);
    }
}
