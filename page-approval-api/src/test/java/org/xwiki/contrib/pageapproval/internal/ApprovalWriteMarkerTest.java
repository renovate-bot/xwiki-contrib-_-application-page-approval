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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ApprovalWriteMarker}.
 *
 * @version $Id$
 */
@ComponentTest
class ApprovalWriteMarkerTest
{
    @InjectMockComponents
    private ApprovalWriteMarker marker;

    @MockComponent
    private Execution execution;

    @BeforeEach
    void setUp()
    {
        when(this.execution.getContext()).thenReturn(new ExecutionContext());
    }

    @Test
    void markedOnlyWhileTheTaskRuns() throws Exception
    {
        assertFalse(this.marker.isWriting());

        assertEquals("done", this.marker.run(() -> {
            assertTrue(this.marker.isWriting());
            return "done";
        }));

        assertFalse(this.marker.isWriting());
    }

    @Test
    void nestedRunsKeepTheOuterMark() throws Exception
    {
        this.marker.run(() -> {
            this.marker.run(() -> null);
            assertTrue(this.marker.isWriting(), "an inner write must not clear the outer one's mark");
            return null;
        });
    }

    @Test
    void markClearedWhenTheTaskFails()
    {
        assertThrows(IllegalStateException.class, () -> this.marker.run(() -> {
            throw new IllegalStateException("failed");
        }));

        assertFalse(this.marker.isWriting());
    }
}
