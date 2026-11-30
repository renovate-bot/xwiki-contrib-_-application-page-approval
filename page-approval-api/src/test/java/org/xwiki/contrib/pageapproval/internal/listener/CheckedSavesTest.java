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
package org.xwiki.contrib.pageapproval.internal.listener;

import org.junit.jupiter.api.Test;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.doc.XWikiDocument;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link CheckedSaves}.
 *
 * @version $Id$
 */
@ComponentTest
class CheckedSavesTest
{
    private static final DocumentReference CHILD = new DocumentReference("xwiki", "Space", "Approvals");

    @InjectMockComponents
    private CheckedSaves checkedSaves;

    @MockComponent
    private Execution execution;

    @Test
    void aCheckedSaveIsRecognizedOnceAndByIdentity()
    {
        when(this.execution.getContext()).thenReturn(new ExecutionContext());
        XWikiDocument checked = new XWikiDocument(CHILD);
        XWikiDocument sameContent = checked.clone();

        this.checkedSaves.mark(checked);

        assertFalse(this.checkedSaves.consume(sameContent), "another instance, equal as it may be");
        assertTrue(this.checkedSaves.consume(checked));
        assertFalse(this.checkedSaves.consume(checked), "used once");
    }

    @Test
    void withoutAnExecutionContextNothingIsChecked()
    {
        XWikiDocument saved = new XWikiDocument(CHILD);

        this.checkedSaves.mark(saved);

        assertFalse(this.checkedSaves.consume(saved));
    }
}
