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

import java.lang.reflect.Field;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.WikiReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link InitializationStatus}.
 *
 * @version $Id$
 */
class InitializationStatusTest
{
    private static final DocumentReference PAGE = new DocumentReference("xwiki", "Space", "Page");

    @Test
    void listsRecordThePagesInOrder()
    {
        InitializationStatus status = status();
        status.entered(PAGE);
        status.skipped(PAGE);
        status.reported(PAGE);

        assertEquals(List.of(PAGE), status.getEntered());
        assertEquals(List.of(PAGE), status.getSkipped());
        assertEquals(List.of(PAGE), status.getReported());
    }

    /**
     * A status stored before a list existed, or under its former name, is read back with that list null: the getters
     * answer an empty list rather than throwing, which broke the administration section on a wiki holding a status
     * saved with "listed" instead of "reported".
     */
    @Test
    void listMissingFromAStoredStatusReadsAsEmpty() throws Exception
    {
        InitializationStatus status = status();
        for (String name : List.of("entered", "skipped", "reported")) {
            Field field = InitializationStatus.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(status, null);
        }

        assertEquals(List.of(), status.getEntered());
        assertEquals(List.of(), status.getSkipped());
        assertEquals(List.of(), status.getReported());
    }

    private InitializationStatus status()
    {
        return new InitializationStatus(InitializationJob.JOB_TYPE, new InitializationRequest(new WikiReference("xwiki")),
            null, null, null);
    }
}
