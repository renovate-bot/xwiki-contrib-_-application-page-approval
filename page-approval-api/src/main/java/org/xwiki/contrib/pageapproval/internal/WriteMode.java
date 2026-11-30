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

/**
 * How long a write to a page's {@code Approvals} child waits for the child's lock.
 *
 * @version $Id$
 */
public enum WriteMode
{
    /**
     * Waits, and reports a failure to its caller: every write but coverage.
     */
    REPORT,

    /**
     * Waits briefly, then gives up, leaving a range short: the coverage listener's writes, which must not delay a
     * save (failing closed).
     */
    SILENT
}
