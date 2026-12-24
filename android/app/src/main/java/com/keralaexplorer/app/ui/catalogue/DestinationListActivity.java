package com.keralaexplorer.app.ui.catalogue;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.data.repository.DestinationQuery;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.data.selection.SelectionStore;
import com.keralaexplorer.app.databinding.ActivityDestinationListBinding;
import com.keralaexplorer.app.ui.auth.LoginActivity;
import com.keralaexplorer.app.ui.common.ErrorMessages;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;
import com.keralaexplorer.app.ui.common.ScreenLayout;
import com.keralaexplorer.app.ui.map.DestinationMapActivity;
import com.keralaexplorer.app.ui.preferences.PreferencesActivity;
import com.keralaexplorer.app.ui.selection.SelectionActivity;
import com.keralaexplorer.app.ui.selection.SelectionUi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Destination list for guests and signed-in users (FR-020 – FR-022, Q-11): search, district and
 * category filters, pagination, and explicit loading, empty, no-results and error states.
 * Signed-in users also get "For you" (FR-024). Every row can be added to the trip selection
 * (FR-040).
 */
public class DestinationListActivity extends AppCompatActivity {

    /** True when opened from login without an account ("Browse as guest"). */
    public static final String EXTRA_GUEST = "com.keralaexplorer.app.extra.GUEST";

    /** Start loading the next page this many rows before the end. */
    private static final int LOAD_MORE_THRESHOLD = 5;
    /** Width, in dp divided by the font scale, below which the filters are stacked. */
    private static final float STACK_FILTERS_BELOW_DP = 360f;

    private ActivityDestinationListBinding binding;
    private DestinationListViewModel viewModel;
    private DestinationAdapter adapter;
    private ListFooterAdapter footerAdapter;
    private List<CodeName> districtOptions = Collections.emptyList();
    private List<CodeName> categoryOptions = Collections.emptyList();
    private boolean searchAndFiltersAvailable = true;
    private boolean forYouAvailable;
    private boolean renderingForYou;
    private boolean resumedOnce;
    private SelectionStore selection;

    @NonNull
    public static Intent intent(@NonNull Context context, boolean guest) {
        return new Intent(context, DestinationListActivity.class).putExtra(EXTRA_GUEST, guest);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityDestinationListBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        arrangeFilters();
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        boolean guest = getIntent().getBooleanExtra(EXTRA_GUEST, false);
        if (guest) {
            binding.toolbar.setSubtitle(R.string.catalogue_guest_subtitle);
        }
        selection = AppContainer.get().getSelectionStore();
        // Destination map (FR-030) and the trip selection (FR-040), for guests and signed-in
        // users alike.
        binding.toolbar.inflateMenu(R.menu.menu_destination_list);
        binding.toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_map) {
                startActivity(DestinationMapActivity.intent(this, guest));
                return true;
            }
            if (item.getItemId() == R.id.action_selection) {
                startActivity(SelectionActivity.intent(this));
                return true;
            }
            return false;
        });
        updateSelectionMenu();

        adapter = new DestinationAdapter(this::openDestination,
                new DestinationAdapter.SelectionCallbacks() {
                    @Override
                    public boolean isSelected(long id) {
                        return selection.contains(id);
                    }

                    @Override
                    public boolean onSelectionChanged(@NonNull View anchor,
                                                      @NonNull DestinationSummaryResponse destination,
                                                      boolean selected) {
                        boolean result = SelectionUi.setSelected(binding.getRoot(), selection,
                                destination.getId(), destination.getName(), selected);
                        updateSelectionMenu();
                        return result;
                    }
                });
        footerAdapter = new ListFooterAdapter(() -> viewModel.loadMore());
        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        binding.list.setLayoutManager(layoutManager);
        binding.list.setAdapter(new ConcatAdapter(adapter, footerAdapter));
        binding.list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy > 0 && layoutManager.findLastVisibleItemPosition()
                        >= adapter.getItemCount() - LOAD_MORE_THRESHOLD) {
                    viewModel.loadMore();
                }
            }
        });

        binding.searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                submitSearch();
                return true;
            }
            return false;
        });
        binding.searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                binding.searchLayout.setError(null);
                // Clearing the field (or its clear icon) removes an active search.
                if (s.length() == 0 && viewModel.currentQuery().getText() != null) {
                    viewModel.search("");
                }
            }
        });
        binding.districtInput.setOnItemClickListener((parent, view, position, id) ->
                viewModel.filterByDistrict(codeAt(districtOptions, position)));
        binding.categoryInput.setOnItemClickListener((parent, view, position, id) ->
                viewModel.filterByCategory(codeAt(categoryOptions, position)));

        // "For you" needs the user's preferences: signed-in users only (FR-024).
        forYouAvailable = !guest && AppContainer.get().getPreferencesRepository().hasSession();
        binding.forYouGroup.setVisibility(forYouAvailable ? View.VISIBLE : View.GONE);
        binding.forYouChip.setContentDescription(getString(R.string.for_you_description));
        binding.forYouChip.setOnCheckedChangeListener((chip, checked) -> {
            if (!renderingForYou) {
                viewModel.setForYou(checked);
            }
        });

        viewModel = new ViewModelProvider(this).get(DestinationListViewModel.class);
        viewModel.getForYou().observe(this, this::renderForYou);
        viewModel.getDistricts().observe(this, options -> {
            districtOptions = options;
            setOptions(binding.districtInput, R.string.catalogue_all_districts, options);
            updateControls();
        });
        viewModel.getCategories().observe(this, options -> {
            categoryOptions = options;
            setOptions(binding.categoryInput, R.string.catalogue_all_categories, options);
            updateControls();
        });
        viewModel.getState().observe(this, this::render);
        viewModel.startIfNeeded();
    }

    private void submitSearch() {
        String text = SearchText.normalise(InputText.of(binding.searchInput.getText()));
        SearchText.Problem problem = SearchText.validate(text);
        if (problem != null) {
            binding.searchLayout.setError(getString(searchProblemRes(problem)));
            return;
        }
        binding.searchLayout.setError(null);
        hideKeyboard();
        viewModel.search(text);
    }

    /**
     * Search and filters are disabled while the server confirms an empty catalogue, with the
     * reason as helper text under the search field (announced by TalkBack with the field). A
     * filter is also disabled while it has no options. The map action is not affected.
     */
    private void updateControls() {
        boolean wasAvailable = searchAndFiltersAvailable;
        DestinationListState state = viewModel.getState().getValue();
        searchAndFiltersAvailable = state == null || state.allowsSearchAndFilters();
        DestinationListViewModel.ForYouState forYou = viewModel.getForYou().getValue();
        boolean forYouOn = forYou != null && forYou.isChipChecked();
        binding.searchLayout.setEnabled(searchAndFiltersAvailable);
        binding.districtLayout.setEnabled(searchAndFiltersAvailable && !districtOptions.isEmpty());
        // "For you" replaces the single category filter while it is on.
        binding.categoryLayout.setEnabled(searchAndFiltersAvailable && !categoryOptions.isEmpty()
                && !forYouOn);
        binding.categoryLayout.setHelperText(forYouOn
                ? getString(R.string.catalogue_category_for_you) : null);
        binding.forYouChip.setEnabled(searchAndFiltersAvailable);
        binding.searchLayout.setHelperText(searchAndFiltersAvailable
                ? null : getString(R.string.catalogue_search_unavailable));
        if (wasAvailable && !searchAndFiltersAvailable) {
            // The empty catalogue is shown for the unnarrowed query; drop unsent text and keyboard.
            binding.searchLayout.setError(null);
            binding.searchInput.setText(null);
            binding.districtInput.setText(getString(R.string.catalogue_all_districts), false);
            binding.categoryInput.setText(getString(R.string.catalogue_all_categories), false);
            hideKeyboard();
        }
    }

    private void render(@NonNull DestinationListState state) {
        updateControls();
        DestinationListState.Status status = state.getStatus();
        boolean content = status == DestinationListState.Status.CONTENT;
        binding.list.setVisibility(content ? View.VISIBLE : View.GONE);
        binding.stateGroup.setVisibility(content ? View.GONE : View.VISIBLE);
        adapter.submitList(content ? new ArrayList<>(state.getItems()) : Collections.emptyList());
        footerAdapter.setFooter(content ? state.getFooter() : DestinationListState.Footer.NONE);
        binding.resultCount.setVisibility(content ? View.VISIBLE : View.GONE);
        if (content) {
            binding.resultCount.setText(getResources().getQuantityString(
                    R.plurals.catalogue_result_count, state.getTotalItems(), state.getTotalItems()));
            return;
        }

        binding.progress.setVisibility(status == DestinationListState.Status.LOADING
                ? View.VISIBLE : View.GONE);
        binding.stateHint.setVisibility(View.GONE);
        binding.stateAction.setVisibility(View.GONE);
        switch (status) {
            case LOADING:
                showState(R.string.catalogue_loading, null);
                break;
            case EMPTY_CATALOGUE:
                showState(R.string.catalogue_empty_title,
                        getString(R.string.catalogue_empty_message));
                break;
            case NO_RESULTS:
                showState(R.string.catalogue_no_results_title,
                        getString(R.string.catalogue_no_results_message));
                showAction(R.string.catalogue_clear, v -> clearSearchAndFilters());
                break;
            case ERROR:
            default:
                renderError(state.getError());
                break;
        }
    }

    private void renderError(@Nullable AppError error) {
        SearchText.Problem searchProblem = searchProblem(error);
        if (searchProblem != null) {
            // The server rejected the search text: say why on the field as well.
            binding.searchLayout.setError(getString(searchProblemRes(searchProblem)));
        }
        showState(R.string.catalogue_error_title, error == null
                ? getString(R.string.error_unexpected)
                : ErrorMessages.describe(getResources(), error));
        if (error != null && error.getKind() == AppError.Kind.UNREACHABLE
                && LocalNetworkPermission.isMissing(this)) {
            binding.stateHint.setText(R.string.local_network_settings_hint);
            binding.stateHint.setVisibility(View.VISIBLE);
        }
        showAction(R.string.catalogue_retry, v -> viewModel.retry());
    }

    private void showState(@StringRes int title, @Nullable String message) {
        binding.stateTitle.setText(title);
        binding.stateMessage.setText(message);
        binding.stateMessage.setVisibility(message == null ? View.GONE : View.VISIBLE);
    }

    private void showAction(@StringRes int label, @NonNull View.OnClickListener listener) {
        binding.stateAction.setText(label);
        binding.stateAction.setOnClickListener(listener);
        binding.stateAction.setVisibility(View.VISIBLE);
    }

    private void renderForYou(@NonNull DestinationListViewModel.ForYouState state) {
        renderingForYou = true;
        binding.forYouChip.setChecked(state.isChipChecked());
        renderingForYou = false;
        if (state.isChipChecked()) {
            binding.categoryInput.setText(getString(R.string.catalogue_all_categories), false);
        }
        binding.forYouMessage.setVisibility(View.GONE);
        binding.forYouAction.setVisibility(View.GONE);
        switch (state.getStatus()) {
            case NO_CATEGORIES:
                showForYouHint(getString(R.string.for_you_no_categories),
                        R.string.for_you_set_preferences,
                        v -> startActivity(PreferencesActivity.settings(this)));
                break;
            case FAILED:
                AppError error = state.getError();
                boolean expired = error != null
                        && error.getKind() == AppError.Kind.SESSION_EXPIRED;
                String reason = error == null ? getString(R.string.error_unexpected)
                        : ErrorMessages.describe(getResources(), error);
                showForYouHint(getString(R.string.for_you_failed) + " " + reason,
                        expired ? R.string.for_you_log_in : R.string.catalogue_retry,
                        expired ? v -> openLogin() : v -> viewModel.setForYou(true));
                break;
            default:
                break;
        }
        updateControls();
    }

    private void showForYouHint(@NonNull String message, @StringRes int action,
                                @NonNull View.OnClickListener listener) {
        binding.forYouMessage.setText(message);
        binding.forYouMessage.setVisibility(View.VISIBLE);
        binding.forYouAction.setText(action);
        binding.forYouAction.setOnClickListener(listener);
        binding.forYouAction.setVisibility(View.VISIBLE);
    }

    private void openLogin() {
        startActivity(new Intent(this, LoginActivity.class)
                .putExtra(LoginActivity.EXTRA_SESSION_EXPIRED, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The selection or preferences may have changed on another screen.
        updateSelectionMenu();
        adapter.notifyItemRangeChanged(0, adapter.getItemCount());
        if (resumedOnce && forYouAvailable) {
            viewModel.refreshForYou();
        }
        resumedOnce = true;
    }

    private void updateSelectionMenu() {
        SelectionUi.bindToolbar(binding.toolbar, selection.size());
    }

    /**
     * Stacks the filters (and, in landscape, the search field) when the window is too narrow
     * for its font size to show them side by side without truncating "All categories".
     */
    private void arrangeFilters() {
        Configuration config = getResources().getConfiguration();
        if (config.screenWidthDp / Math.max(1f, config.fontScale) >= STACK_FILTERS_BELOW_DP) {
            return;
        }
        LinearLayout row = binding.filterRow;
        row.setOrientation(LinearLayout.VERTICAL);
        int gap = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 8,
                getResources().getDisplayMetrics()));
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) child.getLayoutParams();
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.weight = 0;
            params.setMarginStart(0);
            params.topMargin = i == 0 ? 0 : gap;
            child.setLayoutParams(params);
        }
    }

    private void clearSearchAndFilters() {
        viewModel.clearAll();
        binding.searchInput.setText(null);
        binding.searchLayout.setError(null);
        binding.districtInput.setText(getString(R.string.catalogue_all_districts), false);
        binding.categoryInput.setText(getString(R.string.catalogue_all_categories), false);
    }

    private void openDestination(@NonNull DestinationSummaryResponse destination) {
        startActivity(DestinationDetailActivity.intent(this, destination.getId(),
                destination.getName()));
    }

    private void setOptions(@NonNull com.google.android.material.textfield.MaterialAutoCompleteTextView view,
                            @StringRes int allLabel, @NonNull List<CodeName> options) {
        String[] labels = new String[options.size() + 1];
        labels[0] = getString(allLabel);
        for (int i = 0; i < options.size(); i++) {
            labels[i + 1] = options.get(i).getName();
        }
        view.setSimpleItems(labels);
    }

    /** Position 0 is "All …". */
    @Nullable
    private static String codeAt(@NonNull List<CodeName> options, int position) {
        return position <= 0 || position > options.size() ? null : options.get(position - 1).getCode();
    }

    @Nullable
    private static SearchText.Problem searchProblem(@Nullable AppError error) {
        if (error == null || error.getKind() != AppError.Kind.VALIDATION_ERROR) {
            return null;
        }
        for (AppError.FieldError detail : error.getFieldErrors()) {
            if ("q".equals(detail.getField())) {
                SearchText.Problem problem = SearchText.fromServerCode(detail.getCode());
                return problem != null ? problem : SearchText.Problem.TOO_SHORT;
            }
        }
        return null;
    }

    @StringRes
    private static int searchProblemRes(@NonNull SearchText.Problem problem) {
        switch (problem) {
            case TOO_LONG:
                return R.string.catalogue_search_too_long;
            case TOO_MANY_TERMS:
                return R.string.catalogue_search_too_many_terms;
            case TOO_SHORT:
            default:
                return R.string.catalogue_search_too_short;
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.hideSoftInputFromWindow(binding.searchInput.getWindowToken(), 0);
        }
        binding.searchInput.clearFocus();
    }

    /** Null-safe text of an input. */
    static final class InputText {
        private InputText() {
        }

        @NonNull
        static String of(@Nullable CharSequence value) {
            return value == null ? "" : value.toString();
        }
    }

    /** Exposed for tests: the query currently shown. */
    @NonNull
    DestinationQuery currentQuery() {
        return viewModel.currentQuery();
    }
}
