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

import org.xwiki.contrib.pageapproval.ApprovalException;

/**
 * A change to a page's records, applied by {@link ApprovalRecords#update} to the records it has just reloaded under the
 * child's lock.
 *
 * @version $Id$
 */
@FunctionalInterface
public interface RecordsChange
{
    /**
     * @param current the records as stored
     * @return the records to store; the summary's derived fields are recomputed from their events afterwards
     * @throws ApprovalException to abort the write, with nothing saved
     */
    Records apply(Records current) throws ApprovalException;
}
