package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.Collections;
import java.util.List;

/**
 * {@code GET /destinations/{id}} (TECHNICAL_DESIGN §C7.4): the summary plus details. Every
 * detail field may be {@code null}; the app shows unknown values explicitly (FR-025).
 */
public final class DestinationDetailResponse extends DestinationSummaryResponse {

    public static final String FEE_FREE = "FREE";
    public static final String FEE_PAID = "PAID";
    public static final String FEE_VARIES = "VARIES";
    public static final String FEE_UNKNOWN = "UNKNOWN";

    @SerializedName("description")
    @Nullable
    private String description;

    @SerializedName("location_text")
    @Nullable
    private String locationText;

    @SerializedName("categories")
    @Nullable
    private List<CodeName> categories;

    @SerializedName("opening_hours")
    @Nullable
    private List<OpeningPeriod> openingHours;

    @SerializedName("closed_days_of_week")
    @Nullable
    private List<Integer> closedDaysOfWeek;

    /** Planner 1.2: weekdays a cited source says the destination is closed (any hours status). */
    @SerializedName("known_closed_days_of_week")
    @Nullable
    private List<Integer> knownClosedDaysOfWeek;

    @SerializedName("opening_hours_warning")
    @Nullable
    private String openingHoursWarning;

    @SerializedName("entry_fee")
    @Nullable
    private EntryFee entryFee;

    @SerializedName("website_url")
    @Nullable
    private String websiteUrl;

    @SerializedName("notes")
    @Nullable
    private String notes;

    @SerializedName("image")
    @Nullable
    private Image image;

    @SerializedName("source")
    @Nullable
    private Source source;

    @SerializedName("last_verified_on")
    @Nullable
    private String lastVerifiedOn;

    @Nullable
    public String getDescription() {
        return description;
    }

    @Nullable
    public String getLocationText() {
        return locationText;
    }

    @NonNull
    public List<CodeName> getCategories() {
        return categories == null ? Collections.emptyList() : categories;
    }

    @NonNull
    public List<OpeningPeriod> getOpeningHours() {
        return openingHours == null ? Collections.emptyList() : openingHours;
    }

    /** ISO weekdays (1 = Monday) verified as closed; {@code null} when not derivable. */
    @Nullable
    public List<Integer> getClosedDaysOfWeek() {
        return closedDaysOfWeek;
    }

    /**
     * ISO weekdays (1 = Monday) on which a cited source says the destination is closed. Separate
     * from {@link #getClosedDaysOfWeek()}: it is published information, not a verified schedule.
     * Empty when none are recorded or the server predates the field.
     */
    @NonNull
    public List<Integer> getKnownClosedDaysOfWeek() {
        return knownClosedDaysOfWeek == null ? Collections.emptyList() : knownClosedDaysOfWeek;
    }

    @Nullable
    public String getOpeningHoursWarning() {
        return openingHoursWarning;
    }

    @Nullable
    public EntryFee getEntryFee() {
        return entryFee;
    }

    @Nullable
    public String getWebsiteUrl() {
        return websiteUrl;
    }

    @Nullable
    public String getNotes() {
        return notes;
    }

    @Nullable
    public Image getImage() {
        return image;
    }

    @Nullable
    public Source getSource() {
        return source;
    }

    /** {@code YYYY-MM-DD}; {@code null} means never verified. */
    @Nullable
    public String getLastVerifiedOn() {
        return lastVerifiedOn;
    }

    /** One opening period; ISO weekday, local times {@code HH:MM}. */
    public static final class OpeningPeriod {

        @SerializedName("day_of_week")
        private int dayOfWeek;

        @SerializedName("open_time")
        @Nullable
        private String openTime;

        @SerializedName("close_time")
        @Nullable
        private String closeTime;

        public OpeningPeriod() {
        }

        public OpeningPeriod(int dayOfWeek, @Nullable String openTime, @Nullable String closeTime) {
            this.dayOfWeek = dayOfWeek;
            this.openTime = openTime;
            this.closeTime = closeTime;
        }

        public int getDayOfWeek() {
            return dayOfWeek;
        }

        @Nullable
        public String getOpenTime() {
            return openTime;
        }

        @Nullable
        public String getCloseTime() {
            return closeTime;
        }
    }

    /** Adult entry fees in whole rupees, with their status. */
    public static final class EntryFee {

        @SerializedName("status")
        @Nullable
        private String status;

        @SerializedName("domestic_adult_inr")
        @Nullable
        private Integer domesticAdultInr;

        @SerializedName("foreign_adult_inr")
        @Nullable
        private Integer foreignAdultInr;

        public EntryFee() {
        }

        public EntryFee(@Nullable String status, @Nullable Integer domesticAdultInr,
                        @Nullable Integer foreignAdultInr) {
            this.status = status;
            this.domesticAdultInr = domesticAdultInr;
            this.foreignAdultInr = foreignAdultInr;
        }

        @Nullable
        public String getStatus() {
            return status;
        }

        @Nullable
        public Integer getDomesticAdultInr() {
            return domesticAdultInr;
        }

        @Nullable
        public Integer getForeignAdultInr() {
            return foreignAdultInr;
        }
    }

    /** Image served from application-controlled storage, with attribution. */
    public static final class Image {

        @SerializedName("url")
        @Nullable
        private String url;

        @SerializedName("alt_text")
        @Nullable
        private String altText;

        @SerializedName("attribution")
        @Nullable
        private String attribution;

        @SerializedName("licence")
        @Nullable
        private String licence;

        @SerializedName("source_url")
        @Nullable
        private String sourceUrl;

        @Nullable
        public String getUrl() {
            return url;
        }

        @Nullable
        public String getAltText() {
            return altText;
        }

        @Nullable
        public String getAttribution() {
            return attribution;
        }

        @Nullable
        public String getLicence() {
            return licence;
        }

        @Nullable
        public String getSourceUrl() {
            return sourceUrl;
        }
    }

    /** Where the destination data came from (provenance, not verification). */
    public static final class Source {

        @SerializedName("name")
        @Nullable
        private String name;

        @SerializedName("url")
        @Nullable
        private String url;

        @SerializedName("retrieved_on")
        @Nullable
        private String retrievedOn;

        @Nullable
        public String getName() {
            return name;
        }

        @Nullable
        public String getUrl() {
            return url;
        }

        @Nullable
        public String getRetrievedOn() {
            return retrievedOn;
        }
    }
}
