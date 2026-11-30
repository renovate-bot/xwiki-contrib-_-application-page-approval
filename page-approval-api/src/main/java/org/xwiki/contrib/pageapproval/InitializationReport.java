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
package org.xwiki.contrib.pageapproval;

import java.util.List;

import org.xwiki.model.reference.DocumentReference;

/**
 * What the initialization job did on a wiki, as the script service hands it to pages: plain data, read once. The
 * script service never returns the job or its status, because both are mutable: the job's request decides the wiki
 * and the user it runs as, and a script that changed them and ran the job again would act on another wiki as another
 * user.
 *
 * @version $Id$
 */
public final class InitializationReport
{
    private final String state;

    private final List<DocumentReference> entered;

    private final List<DocumentReference> skipped;

    private final List<DocumentReference> reported;

    /**
     * @param state the name of the job's state, such as {@code RUNNING} or {@code FINISHED}
     * @param entered the pages the job entered in the workflow
     * @param skipped the pages already under approval
     * @param reported the pages that carry a workflow class but cannot enter it
     */
    public InitializationReport(String state, List<DocumentReference> entered, List<DocumentReference> skipped,
        List<DocumentReference> reported)
    {
        this.state = state;
        this.entered = List.copyOf(entered);
        this.skipped = List.copyOf(skipped);
        this.reported = List.copyOf(reported);
    }

    /**
     * @return the name of the job's state, such as {@code RUNNING} or {@code FINISHED}
     */
    public String getState()
    {
        return this.state;
    }

    /**
     * @return the pages the job entered in the workflow
     */
    public List<DocumentReference> getEntered()
    {
        return this.entered;
    }

    /**
     * @return the pages already under approval, which the job left alone
     */
    public List<DocumentReference> getSkipped()
    {
        return this.skipped;
    }

    /**
     * @return the pages that carry a workflow class but cannot enter it
     */
    public List<DocumentReference> getReported()
    {
        return this.reported;
    }
}
