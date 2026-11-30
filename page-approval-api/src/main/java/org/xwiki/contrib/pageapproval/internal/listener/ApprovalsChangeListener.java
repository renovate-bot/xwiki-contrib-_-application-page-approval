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

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.xwiki.contrib.pageapproval.internal.ApprovalAction;
import org.xwiki.contrib.pageapproval.internal.ApprovalEvent;
import org.xwiki.contrib.pageapproval.internal.ApprovalState;
import org.xwiki.contrib.pageapproval.internal.ApprovalWriteMarker;
import org.xwiki.contrib.pageapproval.internal.Records;
import org.xwiki.contrib.pageapproval.internal.RecordsMapper;
import org.xwiki.contrib.pageapproval.internal.VersionInfo;
import org.xwiki.bridge.event.DocumentUpdatedEvent;
import org.xwiki.component.annotation.Component;
import org.xwiki.job.Job;
import org.xwiki.job.JobContext;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.CancelableEvent;
import org.xwiki.observation.event.Event;
import org.xwiki.refactoring.job.AbstractCopyOrMoveRequest;

import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.internal.event.UserCreatingDocumentEvent;
import com.xpn.xwiki.internal.event.UserUpdatingDocumentEvent;

/**
 * Guards and follows hand edits of an {@code Approvals} child. Before a hand save (the user events,
 * which oldcore fires only for saves made through the UI or the script API, never for the extension's own), it
 * cancels the saves only the service may make: adding an {@code enter} event, or changing the version or date
 * of a stored one, on any page named {@code Approvals}; and, for the child of a page under approval before the save,
 * removing or altering the current {@code enter} event, leaving no edit rule naming a group or user, changing the
 * delete denial, or granting delete.
 * After an accepted hand save of such a child, it rewrites the summary from the events and adds, rewrites or removes
 * the read restriction so it is present exactly when the page has no approved version.
 *
 * @version $Id$
 */
@Component
@Named(ApprovalsChangeListener.NAME)
@Singleton
public class ApprovalsChangeListener extends AbstractEventListener
{
    /**
     * The listener's name.
     */
    public static final String NAME = "org.xwiki.contrib.pageapproval.internal.listener.ApprovalsChangeListener";

    private static final String APPROVALS = "Approvals";

    private static final String DELETE = "delete";

    @Inject
    private RecordsMapper mapper;

    @Inject
    private ApprovalWriteMarker writeMarker;

    @Inject
    private ApprovalsResync resync;

    @Inject
    private PageStates pageStates;

    @Inject
    private JobContext jobContext;

    @Inject
    private CheckedSaves checkedSaves;

    /**
     * Listens to hand saves of pages and to page saves.
     */
    public ApprovalsChangeListener()
    {
        super(NAME, new UserCreatingDocumentEvent(), new UserUpdatingDocumentEvent(), new DocumentUpdatedEvent());
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        XWikiDocument saved = (XWikiDocument) source;
        if (!APPROVALS.equals(saved.getDocumentReference().getName()) || this.writeMarker.isWriting()) {
            return;
        }
        if (event instanceof DocumentUpdatedEvent) {
            this.resync.afterHandSave(saved);
        } else if (!isCopyOrMoveJob()) {
            String refusal = refusal(saved);
            if (refusal != null) {
                ((CancelableEvent) event).cancel(refusal);
            } else {
                // Checked: ApprovalsMoveListener refuses changes to the approval objects of any save not marked here,
                // since the routes that fire no user save event check none of them.
                this.checkedSaves.mark(saved);
            }
        }
    }

    /**
     * Whether a copy or move job is saving the page. Since XWiki 17.10.13 (XWIKI-24747) such a job's copy or rename of
     * an {@code Approvals} child fires the same user save events as a hand save, but it is no hand save: it carries
     * records the service wrote, along with their page, and refusing it lost a copied page's approvals and made an
     * admin's move with children report an error. Restores save without those events.
     */
    private boolean isCopyOrMoveJob()
    {
        Job job = this.jobContext.getCurrentJob();
        return job != null && job.getRequest() instanceof AbstractCopyOrMoveRequest;
    }

    /**
     * @return why the hand save is refused, or {@code null}
     */
    private String refusal(XWikiDocument saved)
    {
        Records next = this.mapper.read(saved);
        XWikiDocument original = saved.getOriginalDocument();
        Records before = original == null || original.isNew() ? Records.none() : this.mapper.read(original);
        if (addsEnter(before, next)) {
            // Refused on every page named Approvals: no entry path puts a page under approval by hand.
            return "An enter event cannot be added by hand.";
        }
        if (!Objects.equals(before.getSummary().getRestriction(), next.getSummary().getRestriction())) {
            // Refused on every page named Approvals too: the summary's restriction names the WebPreferences rule the
            // extension lifts or rewrites with its own rights, so whoever chose it could have an admin's rule removed.
            return "The read restriction a summary names cannot be changed by hand.";
        }
        ApprovalState state;
        try {
            state = this.pageStates.parentStateBefore(saved, before);
        } catch (Exception e) {
            // Failing closed: records whose page cannot be read are not changed by hand.
            return before.exists() ? "The approval state of the page cannot be read, so its records cannot be changed."
                : null;
        }
        // Any other page can be named Approvals and is otherwise left alone.
        return state == null || !state.isUnderApproval() ? null : refusalForRecords(state, before, next);
    }

    /**
     * @return why a hand save of the child of a page under approval is refused, or {@code null}
     */
    private static String refusalForRecords(ApprovalState state, Records before, Records next)
    {
        String refusal = null;
        if (alters(state.getCurrentEnter(), next)) {
            refusal = "The enter event that puts the page under approval cannot be removed or changed.";
        } else if (next.getRules().stream().noneMatch(Records.Rule::isEditAllowNamingSomeone)) {
            refusal = "The approvers rule must name a group or a user: XWiki ignores a rule naming no one.";
        } else if (!deleteDenials(before).equals(deleteDenials(next)) || grantsDelete(before, next)) {
            refusal = "The delete denial of the approval records cannot be changed.";
        }
        return refusal;
    }

    /**
     * Compares enter events whole, not by number: editing a stored enter event's version or date into one matching
     * the page's history would otherwise put the page under approval by hand.
     */
    private static boolean addsEnter(Records before, Records next)
    {
        Set<List<Object>> stored = before.getEvents().stream().filter(e -> e.getAction() == ApprovalAction.ENTER)
            .map(ApprovalsChangeListener::enterSignature).collect(Collectors.toSet());
        return next.getEvents().stream()
            .anyMatch(e -> e.getAction() == ApprovalAction.ENTER && !stored.contains(enterSignature(e)));
    }

    private static List<Object> enterSignature(ApprovalEvent event)
    {
        return Arrays.<Object>asList(event.getNumber(), event.getVersionNumber(),
            event.getVersionDate() == null ? null : event.getVersionDate().getTime() / 1000);
    }

    private static boolean alters(ApprovalEvent enter, Records next)
    {
        for (ApprovalEvent event : next.getEvents()) {
            if (event.getNumber() == enter.getNumber()) {
                return event.getAction() != ApprovalAction.ENTER
                    || !Objects.equals(event.getVersionNumber(), enter.getVersionNumber())
                    || !(Objects.equals(event.getVersionDate(), enter.getVersionDate())
                        || VersionInfo.sameSecond(event.getVersionDate(), enter.getVersionDate()));
            }
        }
        return true;
    }

    private static Set<Records.Rule> deleteDenials(Records records)
    {
        Set<Records.Rule> denials = new HashSet<>();
        for (Records.Rule rule : records.getRules()) {
            if (!rule.isAllow() && rule.getLevels().contains(DELETE)) {
                denials.add(rule);
            }
        }
        return denials;
    }

    private static boolean grantsDelete(Records before, Records next)
    {
        List<Records.Rule> stored = before.getRules();
        return next.getRules().stream()
            .anyMatch(rule -> rule.isAllow() && rule.getLevels().contains(DELETE) && !stored.contains(rule));
    }
}
