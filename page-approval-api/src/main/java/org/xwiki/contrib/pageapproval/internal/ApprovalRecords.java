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
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.xwiki.contrib.pageapproval.ApprovalException;
import org.xwiki.contrib.pageapproval.ApprovalException.Reason;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.user.UserReference;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.XWikiException;
import com.xpn.xwiki.doc.XWikiDocument;

/**
 * Reads and writes the records of a page in its {@code Approvals} child. Every write reloads the child
 * and saves it while holding the child's lock, so two writes made at once cannot lose one another, and recomputes the
 * summary's derived fields from the events it saves, so the service's own writes cannot make the summary drift from
 * the events. No page other than the child is saved here.
 *
 * @version $Id$
 */
@Component(roles = ApprovalRecords.class)
@Singleton
public class ApprovalRecords
{
    /**
     * How long a {@link WriteMode#REPORT} write waits for the lock (a tuning value, not a contract).
     */
    static final Duration REPORT_WAIT = Duration.ofSeconds(30);

    /**
     * How long a {@link WriteMode#SILENT} write waits for the lock (a tuning value, not a contract).
     */
    static final Duration SILENT_WAIT = Duration.ofSeconds(2);

    @Inject
    private Provider<XWikiContext> contextProvider;

    @Inject
    private VersionHistory versionHistory;

    @Inject
    private ApprovalWriteMarker writeMarker;

    @Inject
    private RecordsMapper mapper;

    private final ConcurrentMap<DocumentReference, ReentrantLock> locks = new ConcurrentHashMap<>();

    private Duration reportWait = REPORT_WAIT;

    private Duration silentWait = SILENT_WAIT;

    /**
     * @param page a page
     * @return its records as stored; {@link Records#none()} for a page with no {@code Approvals} child, a terminal
     *     page included
     * @throws XWikiException when the child cannot be read
     */
    public Records load(DocumentReference page) throws XWikiException
    {
        DocumentReference childReference = ApprovalReferences.child(ApprovalReferences.withoutLocale(page));
        if (childReference == null) {
            return Records.none();
        }
        XWikiContext xcontext = this.contextProvider.get();
        XWikiDocument child = xcontext.getWiki().getDocument(childReference, xcontext);
        return child.isNew() ? Records.none() : this.mapper.read(child);
    }

    /**
     * The restriction a page's records name, when the extension wrote them: its {@code Approvals} child has superadmin
     * as creator, which no user can give a page they create, copy or rename. The restriction of
     * any other child is {@code null}: it names a {@code WebPreferences} rule the extension would lift or rewrite with
     * its own rights, and a user who made the child could have it name an admin's rule. For the records of a page that
     * is not under approval, a deleted page's leftover; those of a page under approval are guarded by their writers,
     * a child created by a route that checks no writer loses its approval objects unless an admin of its space or a
     * job made it, and a save of an existing child that no hand-save check saw may not change them or replace it
     *.
     *
     * @param page a page
     * @param records its records, as loaded
     * @return the restriction they name, or {@code null}
     * @throws XWikiException when the child cannot be read
     */
    public Records.Restriction leftoverRestriction(DocumentReference page, Records records) throws XWikiException
    {
        Records.Restriction restriction = records.getSummary().getRestriction();
        DocumentReference childReference = ApprovalReferences.child(ApprovalReferences.withoutLocale(page));
        if (restriction == null || childReference == null) {
            return null;
        }
        XWikiContext xcontext = this.contextProvider.get();
        XWikiDocument child = xcontext.getWiki().getDocument(childReference, xcontext);
        return !child.isNew() && ApprovalReferences.isSuperadmin(child.getCreatorReference()) ? restriction : null;
    }

    /**
     * Changes a page's records: reloads the child under its lock, applies the change, recomputes the summary's
     * derived fields from the resulting events, and saves the child (created when missing) as the current user.
     *
     * @param pageReference a page
     * @param change the change to apply; returning its argument itself means no change, and nothing is saved
     * @param mode how long to wait for the lock
     * @param saveComment the child's save comment
     * @return the records as saved, the new events with their object numbers
     * @throws ApprovalException when the change aborts, the lock is not available, or the save fails
     */
    public Records update(DocumentReference pageReference, RecordsChange change, WriteMode mode, String saveComment)
        throws ApprovalException
    {
        DocumentReference page = ApprovalReferences.withoutLocale(pageReference);
        DocumentReference childReference = ApprovalReferences.child(page);
        if (childReference == null) {
            throw new ApprovalException(Reason.NOT_UNDER_APPROVAL,
                String.format("The terminal page [%s] has no approval records.", page));
        }
        return withLock(page, mode, () -> {
            XWikiContext xcontext = this.contextProvider.get();
            XWikiDocument child = xcontext.getWiki().getDocument(childReference, xcontext).clone();
            Records current = child.isNew() ? Records.none() : this.mapper.read(child);
            Records next = change.apply(current);
            // A child whose creator is not superadmin is saved even with nothing else to write, to make it superadmin.
            if (next == current && (child.isNew() || ApprovalReferences.isSuperadmin(child.getCreatorReference()))) {
                // Nothing to write: saving anyway would add a child version for nothing.
                return current;
            }
            XWikiDocument pageDocument = xcontext.getWiki().getDocument(page, xcontext);
            this.mapper.write(child, current, next, this.versionHistory.get(pageDocument), xcontext);
            setAuthor(child, xcontext.getUserReference());
            // XWiki grants delete to a page's creator over its page-level denial, so the creator is superadmin, who
            // holds every right already: only admins may delete the records, whoever created or
            // copied the child. The creator only, never an author: superadmin has programming right, and the authors
            // set above decide the rights the child's code runs with.
            child.setCreatorReference(ApprovalReferences.superadmin(childReference));
            this.writeMarker.run(() -> {
                xcontext.getWiki().saveDocument(child, saveComment, xcontext);
                return null;
            });
            return this.mapper.read(child);
        });
    }

    /**
     * Records the acting user as the author of the change. An existing child keeps its effective metadata author,
     * whose rights its object code runs with: approvers may add objects to the child, and a write by an admin who
     * approves must not make that code run with an admin's rights. A new child takes the acting user throughout.
     *
     * @param document the page about to be saved by the extension
     * @param user the acting user
     */
    public static void setAuthor(XWikiDocument document, DocumentReference user)
    {
        if (document.isNew()) {
            document.setAuthorReference(user);
            document.setContentAuthorReference(user);
        } else {
            UserReference effective = document.getAuthors().getEffectiveMetadataAuthor();
            document.setAuthorReference(user);
            document.getAuthors().setEffectiveMetadataAuthor(effective);
        }
    }

    /**
     * Runs a task while holding the lock of a page's {@code Approvals} child, which {@link #update} also takes; the
     * lock is reentrant, so the task may call {@link #update}.
     *
     * @param pageReference a page
     * @param mode how long to wait for the lock
     * @param task what to run
     * @param <T> the task's result type
     * @return the task's result
     * @throws ApprovalException when the lock is not available within the wait, or the task fails
     */
    public <T> T withLock(DocumentReference pageReference, WriteMode mode, Callable<T> task) throws ApprovalException
    {
        DocumentReference page = ApprovalReferences.withoutLocale(pageReference);
        // One lock per Approvals child (the page itself for a terminal page, which has none). The map keeps one entry
        // per page written since startup, a few hundred bytes each; reopen with a weak-valued map if that ever shows.
        DocumentReference key = ApprovalReferences.child(page) == null ? page : ApprovalReferences.child(page);
        ReentrantLock lock = this.locks.computeIfAbsent(key, k -> new ReentrantLock());
        Duration wait = mode == WriteMode.SILENT ? this.silentWait : this.reportWait;
        boolean locked;
        try {
            locked = lock.tryLock(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApprovalException(Reason.WRITE_FAILED,
                String.format("Interrupted while waiting to write the approval records of [%s].", page), e);
        }
        if (!locked) {
            throw new ApprovalException(Reason.WRITE_FAILED,
                String.format("The approval records of [%s] are being written by another task.", page));
        }
        try {
            return task.call();
        } catch (ApprovalException e) {
            throw e;
        } catch (Exception e) {
            throw new ApprovalException(Reason.WRITE_FAILED,
                String.format("Failed to write the approval records of [%s].", page), e);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Shortens the lock waits, for tests.
     *
     * @param report the {@link WriteMode#REPORT} wait
     * @param silent the {@link WriteMode#SILENT} wait
     */
    void setLockWaits(Duration report, Duration silent)
    {
        this.reportWait = report;
        this.silentWait = silent;
    }
}
