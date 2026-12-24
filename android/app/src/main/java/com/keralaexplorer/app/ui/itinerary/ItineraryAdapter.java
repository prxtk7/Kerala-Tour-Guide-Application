package com.keralaexplorer.app.ui.itinerary;

import android.content.Context;
import android.content.res.Resources;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.widget.TextViewCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.databinding.ItemItineraryDayBinding;
import com.keralaexplorer.app.databinding.ItemItineraryHeaderBinding;
import com.keralaexplorer.app.databinding.ItemItineraryLegBinding;
import com.keralaexplorer.app.databinding.ItemItinerarySectionBinding;
import com.keralaexplorer.app.databinding.ItemItineraryStopBinding;
import com.keralaexplorer.app.databinding.ItemItineraryTextBinding;
import com.keralaexplorer.app.databinding.ItemItineraryUnscheduledBinding;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Binds {@link ItineraryRows} (FR-052, FR-053). Every leg shows the "Est." badge unless it is
 * known to come from road routing, and every planned duration says "Est."; the visit length is
 * never described as the destination's curated value.
 */
final class ItineraryAdapter extends RecyclerView.Adapter<ItineraryAdapter.Holder> {

    interface Listener {
        void onDayMap(@NonNull ItineraryResponse.Day day);

        void onDestination(@NonNull DestinationSummaryResponse destination);
    }

    @NonNull
    private final Listener listener;
    @NonNull
    private List<ItineraryRows.Row> rows = Collections.emptyList();
    @Nullable
    private ItineraryResponse itinerary;

    ItineraryAdapter(@NonNull Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    void submit(@NonNull ItineraryResponse value) {
        itinerary = value;
        long[] before = keys(rows);
        rows = new ArrayList<>(ItineraryRows.build(value));
        KeyDiff.dispatch(this, before, keys(rows));
    }

    private static long[] keys(@NonNull List<ItineraryRows.Row> list) {
        long[] keys = new long[list.size()];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = list.get(i).key;
        }
        return keys;
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    @Override
    public long getItemId(int position) {
        return rows.get(position).key;
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).type.ordinal();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        ItineraryRows.Type type = ItineraryRows.Type.values()[viewType];
        switch (type) {
            case HEADER:
                return new Holder(ItemItineraryHeaderBinding.inflate(inflater, parent, false));
            case DAY:
                return new Holder(ItemItineraryDayBinding.inflate(inflater, parent, false));
            case STOP:
                return new Holder(ItemItineraryStopBinding.inflate(inflater, parent, false));
            case RETURN:
                return new Holder(ItemItineraryLegBinding.inflate(inflater, parent, false));
            case UNSCHEDULED_HEADER:
                return new Holder(ItemItinerarySectionBinding.inflate(inflater, parent, false));
            case UNSCHEDULED:
                return new Holder(ItemItineraryUnscheduledBinding.inflate(inflater, parent, false));
            case DAY_EMPTY:
            default:
                return new Holder(ItemItineraryTextBinding.inflate(inflater, parent, false));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ItineraryRows.Row row = rows.get(position);
        Resources res = holder.itemView.getResources();
        switch (row.type) {
            case HEADER:
                bindHeader((ItemItineraryHeaderBinding) holder.binding, res);
                break;
            case DAY:
                bindDay((ItemItineraryDayBinding) holder.binding, res, row);
                break;
            case STOP:
                bindStop((ItemItineraryStopBinding) holder.binding, res, row);
                break;
            case RETURN:
                ItineraryResponse.Day day = row.day;
                bindLeg((ItemItineraryLegBinding) holder.binding, res,
                        day == null ? null : day.getReturnLeg(), row.from, true);
                break;
            case UNSCHEDULED_HEADER:
                ItemItinerarySectionBinding section = (ItemItinerarySectionBinding) holder.binding;
                section.title.setText(res.getString(R.string.itinerary_unscheduled_title,
                        itinerary == null ? 0 : itinerary.getUnscheduled().size()));
                ViewCompat.setAccessibilityHeading(section.title, true);
                break;
            case UNSCHEDULED:
                bindUnscheduled((ItemItineraryUnscheduledBinding) holder.binding, res, row);
                break;
            case DAY_EMPTY:
            default:
                ((ItemItineraryTextBinding) holder.binding).text.setText(R.string.itinerary_day_empty);
                break;
        }
    }

    private void bindHeader(@NonNull ItemItineraryHeaderBinding b, @NonNull Resources res) {
        ItineraryResponse it = itinerary;
        if (it == null) {
            return;
        }
        b.dates.setText(res.getString(R.string.itinerary_dates,
                ItineraryText.shortDate(it.getStartDate()), ItineraryText.shortDate(it.getEndDate())));
        b.meta.setText(res.getString(R.string.itinerary_meta,
                res.getString(ItineraryLabels.tripStyle(it.getTripStyle())),
                res.getString(ItineraryLabels.pace(it.getPace()))));
        ItineraryResponse.Totals totals = it.getTotals();
        int scheduled = 0;
        int unscheduled = it.getUnscheduled().size();
        for (ItineraryResponse.Day day : it.getDays()) {
            scheduled += day.getStops().size();
        }
        String counts = res.getString(R.string.itinerary_stop_counts, scheduled, unscheduled);
        if (totals != null) {
            counts = counts + "\n" + res.getString(R.string.itinerary_totals,
                    ItineraryText.duration(res, totals.getTravelMinutes()),
                    ItineraryText.distance(res, totals.getDistanceMeters()));
        }
        b.totals.setText(counts);
        String status = it.getFeasibilityStatus();
        b.feasibilityTitle.setText(ItineraryLabels.feasibilityTitle(status));
        TextViewCompat.setCompoundDrawablesRelativeWithIntrinsicBounds(b.feasibilityTitle,
                ItineraryLabels.feasibilityIcon(status), 0, 0, 0);
        int message = ItineraryLabels.feasibilityMessage(status);
        b.feasibilityMessage.setVisibility(message == 0 ? View.GONE : View.VISIBLE);
        if (message != 0) {
            b.feasibilityMessage.setText(message);
        }
        b.estimatesBanner.setVisibility(it.hasEstimatedLegs() ? View.VISIBLE : View.GONE);
    }

    private void bindDay(@NonNull ItemItineraryDayBinding b, @NonNull Resources res,
                         @NonNull ItineraryRows.Row row) {
        ItineraryResponse.Day day = row.day;
        if (day == null) {
            return;
        }
        b.title.setText(res.getString(R.string.itinerary_day_title, day.getDayNumber(),
                ItineraryText.date(day.getDate())));
        ViewCompat.setAccessibilityHeading(b.title, true);
        b.hours.setText(res.getString(R.string.itinerary_day_hours,
                ItineraryText.clock(day.getDayStartTime()), ItineraryText.clock(day.getDayEndTime())));
        ItineraryResponse.Point start = day.getStartPoint();
        b.startPoint.setVisibility(start == null ? View.GONE : View.VISIBLE);
        if (start != null) {
            b.startPoint.setText(res.getString(R.string.itinerary_day_start_point, start.getLabel()));
        }
        boolean times = day.getDepartureTime() != null && day.getFinishTime() != null;
        b.times.setVisibility(times ? View.VISIBLE : View.GONE);
        if (times) {
            b.times.setText(res.getString(R.string.itinerary_day_times,
                    ItineraryText.clock(day.getDepartureTime()),
                    ItineraryText.clock(day.getFinishTime())));
        }
        bindIssues(b.issues, res, day.getIssues());
        boolean hasStops = !day.getStops().isEmpty();
        b.mapButton.setVisibility(hasStops ? View.VISIBLE : View.GONE);
        b.mapButton.setContentDescription(
                res.getString(R.string.itinerary_day_map_description, day.getDayNumber()));
        b.mapButton.setOnClickListener(hasStops ? v -> listener.onDayMap(day) : null);
    }

    private void bindStop(@NonNull ItemItineraryStopBinding b, @NonNull Resources res,
                          @NonNull ItineraryRows.Row row) {
        ItineraryResponse.Stop stop = row.stop;
        if (stop == null) {
            return;
        }
        String from = row.from == null || row.from.isEmpty()
                ? res.getString(R.string.itinerary_leg_previous_stop) : row.from;
        bindLeg(b.leg, res, stop.getLeg(), from, false);

        DestinationSummaryResponse destination = stop.getDestination();
        String name = ItineraryRows.name(destination);
        b.number.setText(res.getString(R.string.itinerary_stop_number, stop.getSequenceNumber()));
        b.name.setText(name);
        b.priority.setVisibility(stop.isHighPriority() ? View.VISIBLE : View.GONE);
        b.heading.setContentDescription(res.getString(R.string.itinerary_stop_number_description,
                stop.getSequenceNumber()) + ", " + name
                + (stop.isHighPriority() ? ", " + res.getString(R.string.itinerary_high_priority) : ""));
        ViewCompat.setAccessibilityHeading(b.heading, true);

        b.arrive.setText(res.getString(R.string.itinerary_arrive,
                ItineraryText.clock(stop.getArrivalTime())));
        b.wait.setVisibility(stop.getWaitMinutes() > 0 ? View.VISIBLE : View.GONE);
        if (stop.getWaitMinutes() > 0) {
            b.wait.setText(res.getString(R.string.itinerary_wait,
                    ItineraryText.duration(res, stop.getWaitMinutes())));
        }
        b.visitWindow.setText(res.getString(R.string.itinerary_visit_window,
                ItineraryText.clock(stop.getVisitStartTime()),
                ItineraryText.clock(stop.getDepartureTime())));

        ItineraryLabels.VisitMode mode = ItineraryLabels.visitMode(stop);
        String length = ItineraryText.duration(res, stop.getVisitMinutes());
        b.visitLength.setText(mode == ItineraryLabels.VisitMode.USER_SET
                ? res.getString(R.string.itinerary_visit_length_yours, length)
                : res.getString(R.string.itinerary_visit_length, length));
        boolean differs = mode == ItineraryLabels.VisitMode.PLANNED_DIFFERS_FROM_LISTED
                && destination != null && destination.getVisitMinutes() != null;
        b.visitListed.setVisibility(differs ? View.VISIBLE : View.GONE);
        if (differs) {
            b.visitListed.setText(res.getString(R.string.itinerary_visit_listed,
                    ItineraryText.duration(res, destination.getVisitMinutes()),
                    res.getString(ItineraryLabels.visitBasis(destination.getVisitDurationBasis()))));
        }
        b.hours.setText(ItineraryLabels.hoursStatus(
                destination == null ? null : destination.getOpeningHoursStatus()));
        bindIssues(b.issues, res, stop.getIssues());
        boolean openable = destination != null && destination.isActive();
        b.detailsButton.setVisibility(openable ? View.VISIBLE : View.GONE);
        b.detailsButton.setContentDescription(
                res.getString(R.string.itinerary_open_details_description, name));
        b.detailsButton.setOnClickListener(openable ? v -> listener.onDestination(destination) : null);
    }

    /** One leg: "Est." badge plus text; the row is read as one sentence by TalkBack. */
    private static void bindLeg(@NonNull ItemItineraryLegBinding b, @NonNull Resources res,
                                @Nullable ItineraryResponse.Leg leg, @Nullable String place,
                                boolean isReturn) {
        String where = place == null ? "" : place;
        if (leg == null || !leg.hasRoute()) {
            b.badge.setVisibility(View.GONE);
            String text = res.getString(R.string.itinerary_leg_no_route, where);
            b.legText.setText(text);
            b.legRow.setContentDescription(text);
            return;
        }
        String time = ItineraryText.duration(res, leg.getTravelMinutes());
        Integer meters = leg.getDistanceMeters();
        String distance = meters == null ? "" : ItineraryText.distance(res, meters);
        boolean estimated = leg.isEstimated();
        b.badge.setVisibility(estimated ? View.VISIBLE : View.GONE);
        b.legText.setText(res.getString(isReturn ? R.string.itinerary_leg_return
                : R.string.itinerary_leg_from, where, time, distance));
        String description;
        if (!estimated) {
            description = res.getString(R.string.itinerary_leg_measured_description, where, time,
                    distance);
        } else if (isReturn) {
            description = res.getString(R.string.itinerary_leg_return_description, where, time,
                    distance);
        } else {
            description = res.getString(R.string.itinerary_leg_description, where, time, distance);
        }
        b.legRow.setContentDescription(description);
    }

    private void bindUnscheduled(@NonNull ItemItineraryUnscheduledBinding b, @NonNull Resources res,
                                 @NonNull ItineraryRows.Row row) {
        ItineraryResponse.Unscheduled item = row.unscheduled;
        if (item == null) {
            return;
        }
        b.name.setText(ItineraryRows.name(item.getDestination()));
        b.priority.setVisibility(item.isHighPriority() ? View.VISIBLE : View.GONE);
        b.reason.setText(ItineraryLabels.reason(item.getReason()));
        TextViewCompat.setCompoundDrawablesRelativeWithIntrinsicBounds(b.reason,
                item.getReason() == null ? R.drawable.ic_info : R.drawable.ic_warning, 0, 0, 0);
    }

    /** Issue lines with a severity icon and label (never colour alone). */
    static void bindIssues(@NonNull LinearLayout container, @NonNull Resources res,
                           @NonNull List<ItineraryResponse.Issue> issues) {
        container.removeAllViews();
        Context context = container.getContext();
        for (ItineraryResponse.Issue issue : issues) {
            if (!ItineraryLabels.isShownOnStop(issue.getCode())) {
                continue;
            }
            TextView line = new TextView(context);
            TextViewCompat.setTextAppearance(line,
                    com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            line.setText(res.getString(R.string.issue_line,
                    res.getString(ItineraryLabels.severityLabel(issue.getSeverity())),
                    res.getString(ItineraryLabels.issueMessage(issue.getCode()))));
            TextViewCompat.setCompoundDrawablesRelativeWithIntrinsicBounds(line,
                    ItineraryLabels.severityIcon(issue.getSeverity()), 0, 0, 0);
            line.setCompoundDrawablePadding(Math.round(8 * res.getDisplayMetrics().density));
            int pad = Math.round(4 * res.getDisplayMetrics().density);
            line.setPadding(0, pad, 0, pad);
            container.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        container.setVisibility(container.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        @NonNull
        final ViewBinding binding;

        Holder(@NonNull ViewBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
