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
package org.xwiki.contrib.pageapproval.internal.listener;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;

import com.xpn.xwiki.doc.XWikiDocument;

/**
 * The saves of pages named {@code Approvals} that {@link ApprovalsChangeListener} checked as hand saves in the current
 * request, so that {@link ApprovalsMoveListener} can tell them from saves no user save event reported (a rename made
 * without a move job, among others), whose changes to the approval objects it refuses. XWiki fires the user save
 * event and then the store's saving event on the same document instance ({@code XWiki#checkSavingDocument} and
 * {@code XWiki#saveDocument}, 17.10.13), so a save is recorded by identity, and each record is used once: a later save
 * of another instance, or of the same one once more, is not taken for the checked one.
 *
 * @version $Id$
 */
@Component(roles = CheckedSaves.class)
@Singleton
public class CheckedSaves
{
    private static final String CHECKED = "approval.checkedSaves";

    @Inject
    private Execution execution;

    /**
     * Records a save the hand-save checks let through.
     *
     * @param saved the document about to be saved
     */
    public void mark(XWikiDocument saved)
    {
        Set<XWikiDocument> checked = checked(true);
        if (checked != null) {
            checked.add(saved);
        }
    }

    /**
     * Whether the hand-save checks let this save through, forgetting it.
     *
     * @param saved the document about to be saved
     * @return {@code true} when {@link #mark} recorded this very instance in the current request
     */
    public boolean consume(XWikiDocument saved)
    {
        Set<XWikiDocument> checked = checked(false);
        return checked != null && checked.remove(saved);
    }

    @SuppressWarnings("unchecked")
    private Set<XWikiDocument> checked(boolean create)
    {
        ExecutionContext context = this.execution.getContext();
        if (context == null) {
            return null;
        }
        Set<XWikiDocument> checked = (Set<XWikiDocument>) context.getProperty(CHECKED);
        if (checked == null && create) {
            checked = Collections.newSetFromMap(new IdentityHashMap<>());
            context.setProperty(CHECKED, checked);
        }
        return checked;
    }
}
