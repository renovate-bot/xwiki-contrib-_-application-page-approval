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

import java.io.Writer;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.inject.Named;
import javax.inject.Provider;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.SimpleScriptContext;

import org.apache.velocity.VelocityContext;
import org.apache.velocity.context.Context;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.stubbing.Answer;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContextManager;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.script.ScriptContextManager;
import org.xwiki.security.authorization.AuthorExecutor;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;
import org.xwiki.test.LogLevel;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.test.mockito.MockitoComponentManager;
import org.xwiki.velocity.VelocityEngine;
import org.xwiki.velocity.VelocityManager;
import org.xwiki.velocity.XWikiVelocityException;

import com.xpn.xwiki.XWikiContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ResolverRunner}: each way a resolver fails gives nothing, logged.
 *
 * @version $Id$
 */
@ComponentTest
@ComponentList(ResolverScripts.class)
class ResolverRunnerTest
{
    private static final DocumentReference PAGE =
        new DocumentReference("xwiki", List.of("Demandes", "Fiche1"), "WebHome");

    private static final DocumentReference SOURCE =
        new DocumentReference("xwiki", List.of("XWiki", "PageApproval"), "ApprovalConfiguration");

    private static final DocumentReference AUTHOR = new DocumentReference("xwiki", "XWiki", "Admin");

    private static final DocumentReference GROUP = new DocumentReference("xwiki", "XWiki", "Approvers");

    private static final DocumentReference FICHE_CLASS = new DocumentReference("xwiki", "Demandes", "FicheClass");

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private static final String VELOCITY_SCRIPT = "#set ($approversGroup = 'XWiki.Approvers')";

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    @InjectMockComponents
    private ResolverRunner runner;

    @MockComponent
    private AuthorizationManager authorization;

    @MockComponent
    private AuthorExecutor authorExecutor;

    @MockComponent
    private VelocityManager velocityManager;

    @MockComponent
    private ScriptContextManager scriptContextManager;

    @MockComponent
    private ExecutionContextManager executionContextManager;

    @MockComponent
    private Execution execution;

    @MockComponent
    @Named("current")
    private DocumentReferenceResolver<String> referenceResolver;

    @MockComponent
    private Provider<XWikiContext> contextProvider;

    /**
     * The creating request's context, which a resolver must never change.
     */
    private final XWikiContext xcontext = mock(XWikiContext.class);

    /**
     * The worker's own context.
     */
    private final XWikiContext workerContext = mock(XWikiContext.class);

    private final VelocityEngine velocityEngine = mock(VelocityEngine.class);

    private final ScriptEngine groovyEngine = mock(ScriptEngine.class);

    private final AtomicReference<Object> boundDocRef = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception
    {
        Thread testThread = Thread.currentThread();
        when(this.contextProvider.get())
            .thenAnswer(invocation -> Thread.currentThread() == testThread ? this.xcontext : this.workerContext);
        when(this.authorization.hasAccess(any(Right.class), eq(AUTHOR), any())).thenReturn(true);
        when(this.authorExecutor.call(any(), eq(AUTHOR), eq(SOURCE)))
            .thenAnswer(invocation -> ((Callable<?>) invocation.getArgument(0)).call());
        when(this.velocityManager.getVelocityContext()).thenReturn(new VelocityContext());
        when(this.velocityManager.getVelocityEngine()).thenReturn(this.velocityEngine);
        when(this.referenceResolver.resolve("XWiki.Approvers", new SpaceReference("XWiki", new WikiReference("xwiki"))))
            .thenReturn(GROUP);
        this.componentManager.<ResolverScripts>getInstance(ResolverScripts.class).setGroovyEngine(this.groovyEngine);
    }

    @Test
    void aVelocityResolverGivesTheGroupItSets() throws Exception
    {
        velocity(context -> context.put("approversGroup", "XWiki.Approvers"));

        assertEquals(Optional.of(GROUP), this.runner.run(resolver("velocity"), PAGE, TIMEOUT));

        assertEquals(PAGE, this.boundDocRef.get());
        // Its author's rights, and its author as the current user, in the page's wiki, in a context of its own.
        verify(this.authorExecutor).call(any(), eq(AUTHOR), eq(SOURCE));
        verify(this.workerContext).setUserReference(AUTHOR);
        verify(this.workerContext).setWikiId("xwiki");
        verify(this.xcontext, never()).setUserReference(any());
        verify(this.xcontext, never()).setWikiId(any());
        verify(this.executionContextManager).initialize(any());
        verify(this.execution).removeContext();
    }

    @Test
    void aGroovyResolverGivesTheReferenceItReturns() throws Exception
    {
        ScriptContext scriptContext = new SimpleScriptContext();
        when(this.scriptContextManager.getCurrentScriptContext()).thenReturn(scriptContext);
        when(this.groovyEngine.eval("return docRef", scriptContext)).thenReturn(GROUP);

        assertEquals(Optional.of(GROUP), this.runner.run(resolver("groovy", "return docRef"), PAGE, TIMEOUT));

        assertEquals(PAGE, scriptContext.getAttribute("docRef", ScriptContext.ENGINE_SCOPE));
    }

    @Test
    void aGroovyResolverNeedsItsAuthorToHaveProgrammingRight() throws Exception
    {
        when(this.authorization.hasAccess(Right.PROGRAM, AUTHOR, SOURCE)).thenReturn(false);

        assertEquals(Optional.empty(), this.runner.run(resolver("groovy", "return docRef"), PAGE, TIMEOUT));

        verify(this.groovyEngine, never()).eval(anyString(), any(ScriptContext.class));
        assertFailure("its author [xwiki:XWiki.Admin] lacks the right [programming]");
    }

    @Test
    void aResolverWhoseAuthorIsNotAWikiAdminFails() throws Exception
    {
        when(this.authorization.hasAccess(Right.ADMIN, AUTHOR, new WikiReference("xwiki"))).thenReturn(false);

        assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, TIMEOUT));

        verify(this.velocityEngine, never()).evaluate(any(Context.class), any(Writer.class), anyString(),
            anyString());
        assertFailure("its author [xwiki:XWiki.Admin] is not a wiki admin");
    }

    @Test
    void aVelocityResolverNeedsScriptRight() throws Exception
    {
        when(this.authorization.hasAccess(Right.SCRIPT, AUTHOR, SOURCE)).thenReturn(false);

        assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, TIMEOUT));

        assertFailure("its author [xwiki:XWiki.Admin] lacks the right [script]");
    }

    @Test
    void aResolverWithNoAuthorOrAnUnknownLanguageFails() throws Exception
    {
        ResolverDefinition noAuthor = new ResolverDefinition(FICHE_CLASS, "velocity", VELOCITY_SCRIPT, null, SOURCE);

        assertEquals(Optional.empty(), this.runner.run(noAuthor, PAGE, TIMEOUT));
        assertEquals(Optional.empty(), this.runner.run(resolver("python"), PAGE, TIMEOUT));

        assertFailure("its page has no author");
        assertTrue(this.logCapture.getMessage(1).endsWith("its language [python] is not supported"));
        verify(this.authorExecutor, never()).call(any(), any(), any());
    }

    @Test
    void aResolverThatThrowsFails() throws Exception
    {
        when(this.velocityEngine.evaluate(any(Context.class), any(Writer.class), anyString(), anyString()))
            .thenThrow(new XWikiVelocityException("broken"));

        assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, TIMEOUT));

        assertTrue(this.logCapture.getMessage(0).contains("broken"));
    }

    @Test
    void aResolverThatGivesNoGroupReferenceFails() throws Exception
    {
        velocity(context -> { });
        assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, TIMEOUT));

        velocity(context -> context.put("approversGroup", 42));
        assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, TIMEOUT));

        velocity(context -> context.put("approversGroup", "  "));
        assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, TIMEOUT));

        for (int i = 0; i < 3; i++) {
            assertTrue(this.logCapture.getMessage(i).endsWith("it gave no group reference"));
        }
    }

    @Test
    void aFailedVelocityEvaluationFails() throws Exception
    {
        when(this.velocityEngine.evaluate(any(Context.class), any(Writer.class), anyString(), anyString()))
            .thenReturn(false);

        assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, TIMEOUT));

        assertTrue(this.logCapture.getMessage(0).contains("The Velocity evaluation failed"));
    }

    @Test
    void aResolverRunningPastTheTimeoutFails() throws Exception
    {
        velocity(context -> Thread.sleep(10_000));

        long start = System.currentTimeMillis();
        assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, Duration.ofMillis(200)));

        assertTrue(System.currentTimeMillis() - start < 5_000, "the creating save waits the timeout, no more");
        assertFailure("it ran longer than 200 ms");
    }

    @Test
    void aResolverWaitsWithinItsTimeoutForABusyWorker() throws Exception
    {
        this.runner.setWorkers(1);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        velocity(context -> {
            if (calls.incrementAndGet() == 1) {
                started.countDown();
                release.await(10, TimeUnit.SECONDS);
            }
            context.put("approversGroup", "XWiki.Approvers");
        });
        CompletableFuture<Optional<DocumentReference>> first =
            CompletableFuture.supplyAsync(() -> this.runner.run(resolver("velocity"), PAGE, TIMEOUT));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        CompletableFuture<Optional<DocumentReference>> second =
            CompletableFuture.supplyAsync(() -> this.runner.run(resolver("velocity"), PAGE, TIMEOUT));

        // Two pages created at the same moment: the second waits for the only worker rather than failing.
        Thread.sleep(200);
        assertFalse(second.isDone());
        release.countDown();

        assertEquals(Optional.of(GROUP), first.get(5, TimeUnit.SECONDS));
        assertEquals(Optional.of(GROUP), second.get(5, TimeUnit.SECONDS));
    }

    @Test
    void aResolverFailsWhenNoWorkerFreesWithinItsTimeout() throws Exception
    {
        this.runner.setWorkers(1);
        CountDownLatch release = new CountDownLatch(1);
        // A resolver that ignores interruption keeps its worker after its timeout.
        velocity(context -> {
            while (release.getCount() > 0) {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // Keeps running, as a script stuck in a loop would.
                }
            }
        });
        long waited;
        try {
            assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, Duration.ofMillis(100)));
            long start = System.nanoTime();
            assertEquals(Optional.empty(), this.runner.run(resolver("velocity"), PAGE, Duration.ofMillis(200)));
            waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        } finally {
            release.countDown();
        }

        verify(this.velocityEngine, times(1)).evaluate(any(Context.class), any(Writer.class), anyString(),
            anyString());
        assertTrue(waited >= 190 && waited < 5_000, "it waited its timeout for a worker, no more: " + waited);
        assertTrue(this.logCapture.getMessage(0).endsWith("it ran longer than 100 ms"));
        assertTrue(this.logCapture.getMessage(1).endsWith("no resolver worker was free within 200 ms"));
    }

    private interface ContextAction
    {
        void apply(Context context) throws Exception;
    }

    private void velocity(ContextAction action) throws Exception
    {
        Answer<Boolean> answer = invocation -> {
            Context context = invocation.getArgument(0);
            this.boundDocRef.set(context.get("docRef"));
            action.apply(context);
            return true;
        };
        when(this.velocityEngine.evaluate(any(Context.class), any(Writer.class), anyString(), anyString()))
            .thenAnswer(answer);
    }

    private void assertFailure(String reason)
    {
        assertTrue(this.logCapture.getMessage(0).endsWith(reason), this.logCapture.getMessage(0));
    }

    private static ResolverDefinition resolver(String language)
    {
        return resolver(language, VELOCITY_SCRIPT);
    }

    private static ResolverDefinition resolver(String language, String script)
    {
        return new ResolverDefinition(FICHE_CLASS, language, script, AUTHOR, SOURCE);
    }
}
