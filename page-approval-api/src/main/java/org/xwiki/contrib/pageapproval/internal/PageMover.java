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

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Moves and deletes an {@code Approvals} child with the service's own rights, synchronously, as a marked write. A
 * refactoring job started from a listener would queue behind the user's running move job, since grouped jobs share
 * their lock tree; oldcore's rename runs in place and checks no rights.
 *
 * @version $Id$
 */
@Component(roles = PageMover.class)
@Singleton
public class PageMover
{
    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private ApprovalWriteMarker writeMarker;

    /**
     * @param source the page to move, history and objects included
     * @param target where to move it; must not exist
     * @throws Exception when the move fails
     */
    public void move(DocumentReference source, DocumentReference target) throws Exception
    {
        XWikiContext xcontext = this.contextProvider.get();
        boolean moved = this.writeMarker.run(() -> xcontext.getWiki().renameDocument(source, target, false, List.of(),
            List.of(), xcontext));
        if (!moved) {
            throw new IllegalStateException(String.format("[%s] could not be moved to [%s].", source, target));
        }
    }

    /**
     * @param reference the page to delete, to the recycle bin
     * @throws Exception when the delete fails
     */
    public void delete(DocumentReference reference) throws Exception
    {
        XWikiContext xcontext = this.contextProvider.get();
        XWikiDocument document = xcontext.getWiki().getDocument(reference, xcontext);
        if (!document.isNew()) {
            this.writeMarker.run(() -> {
                xcontext.getWiki().deleteDocument(document, xcontext);
                return null;
            });
        }
    }
}
