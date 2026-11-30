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
package org.xwiki.contrib.pageapproval.internal.job;

import java.util.List;

import org.xwiki.job.AbstractRequest;
import org.xwiki.model.reference.WikiReference;

/**
 * Asks the initialization job to enter a wiki's existing pages.
 *
 * @version $Id$
 */
public class InitializationRequest extends AbstractRequest
{
    private static final long serialVersionUID = 1L;

    /**
     * @param wiki the wiki whose pages the job enters
     */
    public InitializationRequest(WikiReference wiki)
    {
        setId(id(wiki));
    }

    /**
     * @param wiki a wiki
     * @return the id of that wiki's initialization job, which its last status is stored under
     */
    public static List<String> id(WikiReference wiki)
    {
        return List.of("approval", "initialization", wiki.getName());
    }
}
