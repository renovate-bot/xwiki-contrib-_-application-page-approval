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
import java.util.Optional;
import java.util.stream.Collectors;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Computes the approvers group of a page entering the workflow: the group of the one custom resolver
 * whose class the page carries an object of, or the wiki's default group when none applies. Fails closed: an unset
 * default, a resolver failure, a page matched by two resolvers, or a reference that is not an existing group gives
 * nothing, logged, and the caller names {@code XWiki.PageApproval.NoApprovers}.
 *
 * @version $Id$
 */
@Component(roles = ApproversComputer.class)
@Singleton
public class ApproversComputer
{
    @Inject
    private ApprovalConfiguration configuration;

    @Inject
    private ResolverRunner resolverRunner;

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private Logger logger;

    /**
     * @param page the page entering the workflow, as saved
     * @return its approvers group, or empty when none could be computed
     */
    public Optional<DocumentReference> compute(XWikiDocument page)
    {
        DocumentReference reference = ApprovalReferences.withoutLocale(page.getDocumentReference());
        List<ResolverDefinition> matching = this.configuration.getResolvers().stream()
            .filter(resolver -> page.getXObject(resolver.getAppliesToClass()) != null).collect(Collectors.toList());
        Optional<DocumentReference> group;
        if (matching.size() > 1) {
            this.logger.warn("No approvers group for [{}]: it is matched by several resolvers {}.", reference,
                matching);
            return Optional.empty();
        } else if (matching.size() == 1) {
            group = this.resolverRunner.run(matching.get(0), reference, this.configuration.getResolverTimeout());
        } else {
            group = Optional.ofNullable(this.configuration.getDefaultApproversGroup());
            if (group.isEmpty()) {
                this.logger.warn("No approvers group for [{}]: no resolver applies and no default group is set.",
                    reference);
            }
        }
        if (group.isPresent() && !isGroup(group.get())) {
            this.logger.warn("No approvers group for [{}]: [{}] is not an existing group.", reference, group.get());
            return Optional.empty();
        }
        return group;
    }

    private boolean isGroup(DocumentReference reference)
    {
        XWikiContext xcontext = this.contextProvider.get();
        try {
            XWikiDocument group = xcontext.getWiki().getDocument(reference, xcontext);
            return !group.isNew() && group.getXObject(ApprovalReferences.GROUPS_CLASS) != null;
        } catch (XWikiException e) {
            this.logger.warn("Failed to read the group [{}].", reference, e);
            return false;
        }
    }
}
