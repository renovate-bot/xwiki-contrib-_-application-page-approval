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

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.concurrent.BasicThreadFactory;
import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.component.phase.Disposable;
import org.xwiki.component.phase.Initializable;
import org.xwiki.context.Execution;
import org.xwiki.context.ExecutionContext;
import org.xwiki.context.ExecutionContextManager;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.security.authorization.AuthorExecutor;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.Right;

import com.xpn.xwiki.XWikiContext;

/**
 * Runs one custom approvers resolver for one page and returns the reference it gives, or
 * nothing when it fails: its author lacks wiki admin right or the script right its language needs, it throws, it
 * gives no reference, or it does not finish within the timeout, waiting for a worker included. A failure is logged
 * here. Whether the reference names an existing group is the caller's check.
 * <p>
 * A resolver runs on a worker thread, in an execution context of its own: the creating save waits at most the
 * timeout, and a resolver still running past it, which cannot be stopped, holds a worker but never the creating
 * request's context. It runs with its author's rights and with its author as the current user, so its result does not
 * depend on who creates the page.
 *
 * @version $Id$
 */
@Component(roles = ResolverRunner.class)
@Singleton
public class ResolverRunner implements Initializable, Disposable
{
    /**
     * The number of resolvers that can run at once, a tuning value: a resolver that never ends holds a worker for good,
     * and once every worker is held so, resolvers fail at their timeout rather than delay saves longer.
     */
    private static final int WORKERS = 2;

    /**
     * How often a resolver waiting for a worker tries again.
     */
    private static final long WORKER_POLL_MILLIS = 20;

    private static final String FAILED = "The approvers resolver [{}] failed for [{}]: {}";

    private static final String XWIKI_SPACE = "XWiki";

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private AuthorizationManager authorizationManager;

    @Inject
    private AuthorExecutor authorExecutor;

    @Inject
    private ResolverScripts resolverScripts;

    @Inject
    private ExecutionContextManager executionContextManager;

    @Inject
    private Execution execution;

    @Inject
    @Named("current")
    private DocumentReferenceResolver<String> referenceResolver;

    @Inject
    private Logger logger;

    private ThreadPoolExecutor workers;

    @Override
    public void initialize()
    {
        // No queue: a resolver waits for a worker within its own timeout (submit), so a pile of stuck resolvers never
        // delays a save past it.
        this.workers = new ThreadPoolExecutor(WORKERS, WORKERS, 1, TimeUnit.MINUTES, new SynchronousQueue<>(),
            new BasicThreadFactory.Builder().namingPattern("Approvers resolver %d").daemon(true).build());
        this.workers.allowCoreThreadTimeOut(true);
    }

    @Override
    public void dispose()
    {
        this.workers.shutdownNow();
    }

    /**
     * @param resolver the resolver
     * @param page the page whose approvers group is computed, bound as {@code docRef}
     * @param timeout how long the resolver may run
     * @return the reference the resolver gives, resolved in the page's wiki when it is a string; empty when it fails
     */
    public Optional<DocumentReference> run(ResolverDefinition resolver, DocumentReference page, Duration timeout)
    {
        String refusal = refusal(resolver);
        if (refusal != null) {
            this.logger.warn(FAILED, resolver, page, refusal);
            return Optional.empty();
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        Future<Object> result = null;
        try {
            result = submit(resolver, page, deadline);
            if (result == null) {
                this.logger.warn(FAILED, resolver, page,
                    String.format("no resolver worker was free within %d ms", timeout.toMillis()));
                return Optional.empty();
            }
            return toReference(result.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS), page, resolver);
        } catch (TimeoutException e) {
            result.cancel(true);
            this.logger.warn(FAILED, resolver, page, String.format("it ran longer than %d ms", timeout.toMillis()));
        } catch (ExecutionException e) {
            this.logger.warn(FAILED, resolver, page, String.valueOf(e.getCause()), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (result != null) {
                result.cancel(true);
            }
            this.logger.warn(FAILED, resolver, page, "interrupted");
        }
        return Optional.empty();
    }

    /**
     * Waits for a free worker until the deadline. The wait counts against the resolver's timeout, so the creating save
     * never waits longer than it, and only workers held past their own timeout make a healthy resolver fail, not two
     * pages created at the same moment.
     *
     * @return the running resolver, or {@code null} when no worker was free before the deadline
     */
    private Future<Object> submit(ResolverDefinition resolver, DocumentReference page, long deadline)
        throws InterruptedException
    {
        while (true) {
            try {
                return this.workers.submit(() -> runInContext(resolver, page));
            } catch (RejectedExecutionException e) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return null;
                }
                TimeUnit.NANOSECONDS.sleep(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(WORKER_POLL_MILLIS)));
            }
        }
    }

    /**
     * Sets how many resolvers may run at once; for tests.
     *
     * @param size the number of workers
     */
    void setWorkers(int size)
    {
        this.workers.setCorePoolSize(size);
        this.workers.setMaximumPoolSize(size);
    }

    private String refusal(ResolverDefinition resolver)
    {
        DocumentReference author = resolver.getAuthor();
        if (author == null) {
            return "its page has no author";
        }
        if (!this.authorizationManager.hasAccess(Right.ADMIN, author, resolver.getSource().getWikiReference())) {
            return String.format("its author [%s] is not a wiki admin", author);
        }
        boolean groovy = ResolverDefinition.GROOVY.equals(resolver.getLanguage());
        if (!groovy && !ResolverDefinition.VELOCITY.equals(resolver.getLanguage())) {
            return String.format("its language [%s] is not supported", resolver.getLanguage());
        }
        Right scriptRight = groovy ? Right.PROGRAM : Right.SCRIPT;
        if (!this.authorizationManager.hasAccess(scriptRight, author, resolver.getSource())) {
            return String.format("its author [%s] lacks the right [%s]", author, scriptRight.getName());
        }
        return null;
    }

    private Object runInContext(ResolverDefinition resolver, DocumentReference page) throws Exception
    {
        this.executionContextManager.initialize(new ExecutionContext());
        try {
            XWikiContext xcontext = this.contextProvider.get();
            xcontext.setWikiId(page.getWikiReference().getName());
            xcontext.setUserReference(resolver.getAuthor());
            return this.authorExecutor.call(() -> this.resolverScripts.evaluate(resolver, page), resolver.getAuthor(),
                resolver.getSource());
        } finally {
            this.execution.removeContext();
        }
    }

    private Optional<DocumentReference> toReference(Object result, DocumentReference page,
        ResolverDefinition resolver)
    {
        if (result instanceof DocumentReference) {
            return Optional.of((DocumentReference) result);
        }
        if (result instanceof CharSequence && StringUtils.isNotBlank((CharSequence) result)) {
            // In the page's wiki; a bare name in the XWiki space, where groups live, whatever the current space.
            return Optional.of(this.referenceResolver.resolve(result.toString().trim(),
                new SpaceReference(XWIKI_SPACE, page.getWikiReference())));
        }
        this.logger.warn(FAILED, resolver, page, "it gave no group reference");
        return Optional.empty();
    }
}
