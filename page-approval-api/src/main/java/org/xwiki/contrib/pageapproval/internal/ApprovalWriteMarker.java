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

import java.util.concurrent.Callable;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.xwiki.component.annotation.Component;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;

/**
 * Marks the saves the extension makes itself, so the entry, move and change listeners can skip them. The
 * coverage listener ignores the mark, since the service's own page saves (archiving) must keep
 * an approved page covered.
 *
 * @version $Id$
 */
@Component(roles = ApprovalWriteMarker.class)
@Singleton
public class ApprovalWriteMarker
{
    private static final String PROPERTY = "approval.writing";

    @Inject
    private Execution execution;

    /**
     * @return whether the current thread is running one of the extension's own writes
     */
    public boolean isWriting()
    {
        ExecutionContext context = this.execution.getContext();
        return context != null && Boolean.TRUE.equals(context.getProperty(PROPERTY));
    }

    /**
     * @param task a write the extension makes
     * @param <T> the task's result type
     * @return the task's result
     * @throws Exception what the task throws
     */
    public <T> T run(Callable<T> task) throws Exception
    {
        ExecutionContext context = this.execution.getContext();
        if (context == null) {
            // No context to mark, and none for a listener to read: the task runs unmarked.
            return task.call();
        }
        Object previous = context.getProperty(PROPERTY);
        context.setProperty(PROPERTY, Boolean.TRUE);
        try {
            return task.call();
        } finally {
            if (previous == null) {
                context.removeProperty(PROPERTY);
            } else {
                context.setProperty(PROPERTY, previous);
            }
        }
    }
}
