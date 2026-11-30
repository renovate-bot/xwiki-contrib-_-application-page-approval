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

import java.util.Date;
import java.util.Objects;

/**
 * One version in a page's history: its number and its date. A record names a version by both, so that a record left
 * by a deleted page never matches a page later created at the same reference.
 *
 * @version $Id$
 */
public final class VersionInfo
{
    private static final long MILLISECONDS_PER_SECOND = 1000L;

    private final String number;

    private final Date date;

    /**
     * @param number the version number, for instance {@code 2.1}
     * @param date the date of that version
     */
    public VersionInfo(String number, Date date)
    {
        this.number = number;
        this.date = date == null ? null : new Date(date.getTime());
    }

    /**
     * @return the version number
     */
    public String getNumber()
    {
        return this.number;
    }

    /**
     * @return the date of the version
     */
    public Date getDate()
    {
        return this.date == null ? null : new Date(this.date.getTime());
    }

    /**
     * @param otherNumber a version number a record stores
     * @param otherDate the version date the record stores
     * @return whether the record names this version
     */
    public boolean matches(String otherNumber, Date otherDate)
    {
        return Objects.equals(this.number, otherNumber) && sameSecond(this.date, otherDate);
    }

    /**
     * Dates are compared to the second: a database that drops milliseconds would otherwise make no record match.
     *
     * @param first a date
     * @param second another date
     * @return whether both name the same second, both being non-null
     */
    public static boolean sameSecond(Date first, Date second)
    {
        return first != null && second != null
            && first.getTime() / MILLISECONDS_PER_SECOND == second.getTime() / MILLISECONDS_PER_SECOND;
    }

    @Override
    public String toString()
    {
        return this.number;
    }
}
