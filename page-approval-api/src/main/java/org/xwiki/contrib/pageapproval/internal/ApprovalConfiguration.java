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
import java.util.Collection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.WikiReference;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.objects.BaseProperty;

/**
 * The wiki-level settings of the approval workflow, read from
 * {@code XWiki.PageApproval.ApprovalConfiguration} in the current wiki. A missing page, object or value reads as the
 * default: no default approvers group, no workflow class (so no page enters the workflow), the default whitelist alone,
 * and a five-second resolver timeout. The extension reads no {@code xwiki.properties} setting.
 *
 * @version $Id$
 */
@Component(roles = ApprovalConfiguration.class)
@Singleton
public class ApprovalConfiguration
{
    /**
     * The resolver timeout when none is configured (a default, not a requirement).
     */
    public static final Duration DEFAULT_RESOLVER_TIMEOUT = Duration.ofSeconds(5);

    private static final String DEFAULT_APPROVERS_GROUP = "defaultApproversGroup";

    private static final String WORKFLOW_CLASSES = "workflowClasses";

    private static final String WHITELISTED_CLASSES = "whitelistedClasses";

    private static final String RESOLVER_TIMEOUT = "resolverTimeout";

    private static final String APPLIES_TO_CLASS = "appliesToClass";

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    @Named("current")
    private DocumentReferenceResolver<String> referenceResolver;

    @Inject
    private Logger logger;

    /**
     * @return the group a page entering the workflow gets when no custom resolver applies, or {@code null} when none
     *     is set
     */
    public DocumentReference getDefaultApproversGroup()
    {
        BaseObject settings = getSettings();
        String value = settings == null ? null : settings.getStringValue(DEFAULT_APPROVERS_GROUP);
        return StringUtils.isBlank(value) ? null : resolve(value.trim());
    }

    /**
     * @return the classes an object of which, on a page's first save, puts the page in the workflow;
     *     empty when none is configured
     */
    public Set<DocumentReference> getWorkflowClasses()
    {
        return getClassList(WORKFLOW_CLASSES);
    }

    /**
     * @return the whitelisted classes as admins list them, which may leave out the default classes the
     *     list starts with; the default list when the list was never set, as on a page with no settings object
     */
    public Set<DocumentReference> getWhitelistedClasses()
    {
        BaseObject settings = getSettings();
        if (settings != null && settings.safeget(WHITELISTED_CLASSES) != null) {
            return getClassList(WHITELISTED_CLASSES);
        }
        Set<DocumentReference> classes = new LinkedHashSet<>();
        WikiReference wiki = getCurrentWiki();
        ApprovalReferences.DEFAULT_WHITELIST.forEach(local -> classes.add(new DocumentReference(local, wiki)));
        return classes;
    }

    /**
     * @return how long a custom approvers resolver may run before it counts as failing
     */
    public Duration getResolverTimeout()
    {
        BaseObject settings = getSettings();
        int seconds = settings == null ? 0 : settings.getIntValue(RESOLVER_TIMEOUT, 0);
        return seconds > 0 ? Duration.ofSeconds(seconds) : DEFAULT_RESOLVER_TIMEOUT;
    }

    /**
     * The custom approvers resolvers, each with the effective metadata author of the
     * configuration page, whose rights it runs with: the user who last saved the page, whatever the page's content
     * author. A resolver whose class is blank is left out.
     *
     * @return the resolvers, in object order; empty when none is defined or the page cannot be read
     */
    public List<ResolverDefinition> getResolvers()
    {
        List<ResolverDefinition> resolvers = new ArrayList<>();
        XWikiDocument page = getConfigurationDocument();
        if (page != null) {
            for (BaseObject object : page.getXObjects(ApprovalReferences.RESOLVER_CLASS)) {
                String appliesTo = object == null ? null : object.getStringValue(APPLIES_TO_CLASS);
                if (StringUtils.isNotBlank(appliesTo)) {
                    resolvers.add(new ResolverDefinition(resolve(appliesTo.trim()), object.getStringValue("language"),
                        object.getStringValue("script"), page.getAuthorReference(), page.getDocumentReference()));
                }
            }
        }
        return resolvers;
    }

    private Set<DocumentReference> getClassList(String property)
    {
        Set<DocumentReference> classes = new LinkedHashSet<>();
        BaseObject settings = getSettings();
        BaseProperty<?> stored = settings == null ? null : (BaseProperty<?>) settings.safeget(property);
        Object value = stored == null ? null : stored.getValue();
        // A list property holds a list; a property an admin edited to single-valued holds one string.
        Collection<?> values = value instanceof Collection ? (Collection<?>) value : Collections.singleton(value);
        for (Object item : values) {
            if (item != null && StringUtils.isNotBlank(item.toString())) {
                classes.add(resolve(item.toString().trim()));
            }
        }
        return classes;
    }

    private DocumentReference resolve(String value)
    {
        // Relative references are read relative to the configuration page, in the current wiki.
        return this.referenceResolver.resolve(value, getConfigurationPage());
    }

    private EntityReference getConfigurationPage()
    {
        return new DocumentReference(ApprovalReferences.CONFIGURATION_PAGE, getCurrentWiki());
    }

    private WikiReference getCurrentWiki()
    {
        return this.contextProvider.get().getWikiReference();
    }

    private BaseObject getSettings()
    {
        XWikiDocument page = getConfigurationDocument();
        return page == null ? null : page.getXObject(ApprovalReferences.CONFIGURATION_CLASS);
    }

    private XWikiDocument getConfigurationDocument()
    {
        XWikiContext xcontext = this.contextProvider.get();
        try {
            return xcontext.getWiki().getDocument(getConfigurationPage(), xcontext);
        } catch (XWikiException e) {
            this.logger.error("Failed to read the approval configuration, using the defaults.", e);
            return null;
        }
    }
}
