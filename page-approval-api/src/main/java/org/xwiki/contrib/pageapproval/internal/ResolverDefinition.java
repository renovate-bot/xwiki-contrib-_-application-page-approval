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

import org.xwiki.model.reference.DocumentReference;

/**
 * One custom approvers resolver, as read from an {@code ApproversResolverClass} object on the
 * configuration page, with the author whose rights it runs with.
 *
 * @version $Id$
 */
public final class ResolverDefinition
{
    /**
     * The resolver language whose scripts need programming right.
     */
    public static final String GROOVY = "groovy";

    /**
     * The resolver language evaluated by the Velocity engine.
     */
    public static final String VELOCITY = "velocity";

    private final DocumentReference appliesToClass;

    private final String language;

    private final String script;

    private final DocumentReference author;

    private final DocumentReference source;

    /**
     * @param appliesToClass the class whose objects select the pages the resolver applies to
     * @param language {@link #VELOCITY} or {@link #GROOVY}, as stored
     * @param script the script
     * @param author the effective metadata author of the page holding the resolver, or {@code null}
     * @param source the page holding the resolver
     */
    public ResolverDefinition(DocumentReference appliesToClass, String language, String script,
        DocumentReference author, DocumentReference source)
    {
        this.appliesToClass = appliesToClass;
        this.language = language;
        this.script = script;
        this.author = author;
        this.source = source;
    }

    /**
     * @return the class whose objects select the pages the resolver applies to
     */
    public DocumentReference getAppliesToClass()
    {
        return this.appliesToClass;
    }

    /**
     * @return the script language, as stored
     */
    public String getLanguage()
    {
        return this.language;
    }

    /**
     * @return the script
     */
    public String getScript()
    {
        return this.script;
    }

    /**
     * @return the author whose rights the resolver runs with, or {@code null}
     */
    public DocumentReference getAuthor()
    {
        return this.author;
    }

    /**
     * @return the page holding the resolver
     */
    public DocumentReference getSource()
    {
        return this.source;
    }

    @Override
    public String toString()
    {
        return String.format("%s resolver for [%s] on [%s]", this.language, this.appliesToClass, this.source);
    }
}
