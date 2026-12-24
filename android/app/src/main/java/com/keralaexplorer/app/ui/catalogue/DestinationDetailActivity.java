package com.keralaexplorer.app.ui.catalogue;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.ViewModelProvider;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.model.DestinationDetailResponse;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.databinding.ActivityDestinationDetailBinding;
import com.keralaexplorer.app.databinding.ItemFactBinding;
import com.keralaexplorer.app.ui.selection.SelectionUi;
import com.keralaexplorer.app.ui.common.ErrorMessages;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;
import com.keralaexplorer.app.ui.common.ScreenLayout;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Destination details (FR-023). Every field may be missing: unknown or unverified information is
 * stated explicitly and never guessed (FR-025, AC-012).
 */
public class DestinationDetailActivity extends AppCompatActivity {

    static final String EXTRA_ID = "com.keralaexplorer.app.extra.DESTINATION_ID";
    static final String EXTRA_NAME = "com.keralaexplorer.app.extra.DESTINATION_NAME";

    private ActivityDestinationDetailBinding binding;
    private DestinationDetailViewModel viewModel;
    @Nullable
    private okhttp3.Call imageCall;
    @Nullable
    private String shownImageUrl;
    @Nullable
    private DestinationDetailResponse shown;

    @NonNull
    public static Intent intent(@NonNull Context context, long id, @Nullable String name) {
        return new Intent(context, DestinationDetailActivity.class)
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_NAME, name);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityDestinationDetailBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        String name = getIntent().getStringExtra(EXTRA_NAME);
        if (name != null) {
            binding.toolbar.setTitle(name);
        }
        ViewCompat.setAccessibilityHeading(binding.name, true);
        label(binding.districtFact, R.string.detail_district);
        label(binding.locationFact, R.string.detail_location);
        label(binding.categoriesFact, R.string.detail_categories);
        label(binding.coordinatesFact, R.string.detail_coordinates);
        label(binding.visitFact, R.string.detail_visit);
        label(binding.hoursFact, R.string.detail_hours);
        label(binding.feeFact, R.string.detail_fee);
        label(binding.notesFact, R.string.detail_notes);
        label(binding.sourceFact, R.string.detail_source);
        label(binding.verifiedFact, R.string.detail_last_verified);

        viewModel = new ViewModelProvider(this).get(DestinationDetailViewModel.class);
        viewModel.getState().observe(this, this::render);
        binding.retryButton.setOnClickListener(v -> viewModel.retry());
        binding.selectionButton.setOnClickListener(v -> toggleSelection());
        viewModel.startIfNeeded(getIntent().getLongExtra(EXTRA_ID, 0));
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The selection may have changed on another screen.
        renderSelection();
    }

    /**
     * "Add to selection" / "Remove from selection" (FR-040). A destination that is no longer
     * listed can only be removed.
     */
    private void renderSelection() {
        DestinationDetailResponse d = shown;
        if (d == null) {
            binding.selectionButton.setVisibility(View.GONE);
            return;
        }
        boolean selected = AppContainer.get().getSelectionStore().contains(d.getId());
        SelectionUi.bindButton(binding.selectionButton, selected);
        binding.selectionButton.setVisibility(selected || d.isActive() ? View.VISIBLE : View.GONE);
    }

    private void toggleSelection() {
        DestinationDetailResponse d = shown;
        if (d == null) {
            return;
        }
        boolean selected = AppContainer.get().getSelectionStore().contains(d.getId());
        SelectionUi.setSelected(binding.getRoot(), AppContainer.get().getSelectionStore(),
                d.getId(), d.getName(), !selected);
        renderSelection();
    }

    @Override
    protected void onDestroy() {
        if (imageCall != null) {
            imageCall.cancel();
        }
        super.onDestroy();
    }

    private void render(@NonNull DestinationDetailViewModel.State state) {
        boolean loaded = state.status == DestinationDetailViewModel.State.Status.LOADED
                && state.destination != null;
        binding.content.setVisibility(loaded ? View.VISIBLE : View.GONE);
        binding.stateGroup.setVisibility(loaded ? View.GONE : View.VISIBLE);
        boolean loading = state.status == DestinationDetailViewModel.State.Status.LOADING;
        binding.progress.setVisibility(loading ? View.VISIBLE : View.GONE);
        boolean failed = state.status == DestinationDetailViewModel.State.Status.ERROR;
        binding.stateTitle.setVisibility(failed ? View.VISIBLE : View.GONE);
        binding.stateMessage.setVisibility(failed ? View.VISIBLE : View.GONE);
        binding.stateHint.setVisibility(View.GONE);
        AppError error = state.error;
        // A missing destination cannot be fixed by retrying.
        binding.retryButton.setVisibility(failed && error != null
                && error.getKind() != AppError.Kind.NOT_FOUND ? View.VISIBLE : View.GONE);
        if (failed) {
            binding.stateTitle.setText(R.string.detail_error_title);
            binding.stateMessage.setText(error == null ? getString(R.string.error_unexpected)
                    : ErrorMessages.describe(getResources(), error));
            if (error != null && error.getKind() == AppError.Kind.UNREACHABLE
                    && LocalNetworkPermission.isMissing(this)) {
                binding.stateHint.setText(R.string.local_network_settings_hint);
                binding.stateHint.setVisibility(View.VISIBLE);
            }
        }
        if (loaded) {
            show(state.destination);
        }
    }

    private void show(@NonNull DestinationDetailResponse d) {
        Resources res = getResources();
        binding.toolbar.setTitle(d.getName());
        binding.name.setText(d.getName());
        binding.inactiveNotice.setVisibility(d.isActive() ? View.GONE : View.VISIBLE);
        shown = d;
        renderSelection();
        setOrHide(binding.shortDescription, DestinationFacts.text(d.getShortDescription()));
        setOrHide(binding.description, DestinationFacts.text(d.getDescription()));

        value(binding.districtFact, DestinationText.name(d.getDistrict()));
        value(binding.locationFact, DestinationFacts.text(d.getLocationText()));
        value(binding.categoriesFact, categories(d));
        value(binding.coordinatesFact, d.getLatitude() == null || d.getLongitude() == null ? null
                : getString(R.string.detail_coordinates_value, d.getLatitude(), d.getLongitude()));
        value(binding.visitFact, visit(res, d));
        value(binding.hoursFact, hours(res, d));
        value(binding.feeFact, feeWithNote(res, d.getEntryFee()));

        String website = DestinationFacts.text(d.getWebsiteUrl());
        binding.websiteButton.setVisibility(DestinationFacts.isWebLink(website) ? View.VISIBLE : View.GONE);
        binding.websiteButton.setOnClickListener(v -> openLink(website));

        String notes = DestinationFacts.text(d.getNotes());
        binding.notesFact.getRoot().setVisibility(notes == null ? View.GONE : View.VISIBLE);
        value(binding.notesFact, notes);

        DestinationDetailResponse.Source source = d.getSource();
        String sourceName = source == null ? null : DestinationFacts.text(source.getName());
        String retrieved = source == null ? null : date(source.getRetrievedOn());
        value(binding.sourceFact, sourceName == null ? null : retrieved == null ? sourceName
                : getString(R.string.detail_source_retrieved, sourceName, retrieved));
        String sourceUrl = source == null ? null : DestinationFacts.text(source.getUrl());
        binding.sourceButton.setVisibility(DestinationFacts.isWebLink(sourceUrl) ? View.VISIBLE : View.GONE);
        binding.sourceButton.setOnClickListener(v -> openLink(sourceUrl));

        String verified = date(d.getLastVerifiedOn());
        value(binding.verifiedFact, verified == null ? getString(R.string.detail_never_verified) : verified);

        showImage(d.getImage());
    }

    @Nullable
    private static String categories(@NonNull DestinationDetailResponse d) {
        List<String> names = new ArrayList<>();
        for (CodeName category : d.getCategories()) {
            String name = DestinationText.name(category);
            if (name != null) {
                names.add(name);
            }
        }
        if (names.isEmpty()) {
            return DestinationText.name(d.getPrimaryCategory());
        }
        return String.join(", ", names);
    }

    @NonNull
    private static String visit(@NonNull Resources res, @NonNull DestinationDetailResponse d) {
        String duration = DestinationText.duration(res, d.getVisitMinutes());
        if (duration == null) {
            return res.getString(R.string.detail_visit_unknown);
        }
        String basis = d.getVisitDurationBasis();
        if (com.keralaexplorer.app.data.model.DestinationSummaryResponse.BASIS_CURATED.equals(basis)) {
            return res.getString(R.string.detail_visit_curated, duration);
        }
        if (com.keralaexplorer.app.data.model.DestinationSummaryResponse.BASIS_CATEGORY_DEFAULT
                .equals(basis)) {
            return res.getString(R.string.detail_visit_default, duration);
        }
        return res.getString(R.string.catalogue_visit_about, duration);
    }

    @NonNull
    static String hours(@NonNull Resources res, @NonNull DestinationDetailResponse d) {
        DestinationFacts.HoursMode mode = DestinationFacts.hoursMode(d.getOpeningHoursStatus());
        // Planner 1.2: a published weekly closure is its own line, never a verified schedule.
        String closures = knownClosures(res, DestinationFacts.knownClosedDays(d));
        if (mode == DestinationFacts.HoursMode.UNKNOWN) {
            String unknown = res.getString(R.string.hours_unknown);
            return closures == null ? unknown : unknown + '\n' + closures;
        }
        if (mode == DestinationFacts.HoursMode.ALWAYS_OPEN) {
            return res.getString(R.string.hours_always_open);
        }
        StringBuilder text = new StringBuilder();
        if (mode == DestinationFacts.HoursMode.UNVERIFIED) {
            text.append(res.getString(R.string.hours_not_verified)).append(". ")
                    .append(res.getString(R.string.hours_provisional_note)).append('\n');
        }
        if (closures != null) {
            text.append(closures).append('\n');
        }
        for (DestinationFacts.DayHours day : DestinationFacts.weeklyHours(d)) {
            String value;
            if (!day.periods.isEmpty()) {
                value = String.join(", ", day.periods);
            } else if (day.closed) {
                value = res.getString(R.string.hours_closed);
            } else if (day.knownClosed) {
                value = res.getString(R.string.hours_closed_published);
            } else {
                value = res.getString(R.string.hours_none_listed);
            }
            String dayName = DayOfWeek.of(day.dayOfWeek)
                    .getDisplayName(TextStyle.FULL, Locale.getDefault());
            text.append(res.getString(R.string.detail_day_line, dayName, value)).append('\n');
        }
        return text.toString().trim();
    }

    /** "Closed on Mondays (published by source)"; {@code null} when no closure is listed. */
    @Nullable
    static String knownClosures(@NonNull Resources res, @NonNull List<Integer> days) {
        if (days.isEmpty()) {
            return null;
        }
        String[] names = res.getStringArray(R.array.known_closed_weekdays);
        String joined = names[days.get(0) - 1];
        for (int index = 1; index < days.size(); index++) {
            String name = names[days.get(index) - 1];
            joined = index == days.size() - 1
                    ? res.getString(R.string.known_closed_days_pair, joined, name)
                    : res.getString(R.string.known_closed_days_list, joined, name);
        }
        return res.getString(R.string.known_closed_days, joined);
    }

    @NonNull
    static String fee(@NonNull Resources res, @Nullable DestinationDetailResponse.EntryFee fee) {
        switch (DestinationFacts.feeMode(fee)) {
            case FREE:
                return res.getString(R.string.fee_free);
            case VARIES:
                return res.getString(R.string.fee_varies);
            case PAID:
                Integer domestic = fee.getDomesticAdultInr();
                Integer foreign = fee.getForeignAdultInr();
                if (domestic == null && foreign == null) {
                    // A charge is confirmed but no amount is assigned to a visitor type; any
                    // published undifferentiated amount stays in the notes, never inferred here.
                    return res.getString(R.string.fee_paid_amounts_not_listed);
                }
                return (domestic == null ? res.getString(R.string.fee_domestic_unknown)
                        : res.getString(R.string.fee_domestic, domestic)) + '\n'
                        + (foreign == null ? res.getString(R.string.fee_foreign_unknown)
                        : res.getString(R.string.fee_foreign, foreign));
            case UNKNOWN:
            default:
                return res.getString(R.string.fee_unknown);
        }
    }

    /**
     * {@link #fee} plus, when amounts are listed, a note that they are published figures and
     * not verified current prices (the catalogue records what a source published).
     */
    @NonNull
    static String feeWithNote(@NonNull Resources res,
                              @Nullable DestinationDetailResponse.EntryFee fee) {
        String text = fee(res, fee);
        boolean amountsListed = DestinationFacts.feeMode(fee) == DestinationFacts.FeeMode.PAID
                && (fee.getDomesticAdultInr() != null || fee.getForeignAdultInr() != null);
        return amountsListed ? text + '\n' + res.getString(R.string.fee_published_note) : text;
    }

    private void showImage(@Nullable DestinationDetailResponse.Image image) {
        String url = image == null ? null : DestinationFacts.text(image.getUrl());
        if (url == null) {
            binding.image.setVisibility(View.GONE);
            binding.imageCredit.setVisibility(View.GONE);
            return;
        }
        List<String> credit = new ArrayList<>();
        String attribution = DestinationFacts.text(image.getAttribution());
        String licence = DestinationFacts.text(image.getLicence());
        if (attribution != null) {
            credit.add(getString(R.string.detail_image_credit, attribution));
        }
        if (licence != null) {
            credit.add(getString(R.string.detail_image_licence, licence));
        }
        binding.imageCredit.setText(String.join(" · ", credit));
        binding.image.setContentDescription(DestinationFacts.text(image.getAltText()));
        if (url.equals(shownImageUrl)) {
            return;
        }
        shownImageUrl = url;
        int width = getResources().getDisplayMetrics().widthPixels;
        imageCall = RemoteImage.load(AppContainer.get().getPublicHttpClient(), url, binding.image,
                width, new RemoteImage.Listener() {
                    @Override
                    public void onLoaded(@NonNull android.graphics.Bitmap bitmap) {
                        binding.image.setImageBitmap(bitmap);
                        binding.image.setVisibility(View.VISIBLE);
                        binding.imageCredit.setVisibility(credit.isEmpty() ? View.GONE : View.VISIBLE);
                    }

                    @Override
                    public void onFailed() {
                        binding.image.setVisibility(View.GONE);
                        binding.imageCredit.setVisibility(View.GONE);
                    }
                });
    }

    private void openLink(@Nullable String url) {
        if (!DestinationFacts.isWebLink(url)) {
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim()))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.detail_no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    /** {@code YYYY-MM-DD} in the user's locale; the raw value if unparseable; {@code null} if absent. */
    @Nullable
    private static String date(@Nullable String isoDate) {
        String value = DestinationFacts.text(isoDate);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value)
                    .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
        } catch (DateTimeParseException e) {
            return value;
        }
    }

    private void label(@NonNull ItemFactBinding fact, int labelRes) {
        fact.factLabel.setText(labelRes);
    }

    private void value(@NonNull ItemFactBinding fact, @Nullable String value) {
        fact.factValue.setText(value == null ? getString(R.string.detail_not_provided) : value);
    }

    private static void setOrHide(@NonNull android.widget.TextView view, @Nullable String text) {
        view.setText(text);
        view.setVisibility(text == null ? View.GONE : View.VISIBLE);
    }
}
