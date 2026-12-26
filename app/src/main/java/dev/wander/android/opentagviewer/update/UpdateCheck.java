package dev.wander.android.opentagviewer.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import lombok.Value;

/**
 * Asks GitHub whether a newer app release than this one has been published.
 *
 * <p><b>Opt-in, and the reason is the request itself:</b> it tells GitHub this phone's IP
 * address. So nothing calls this unless the user turned update checks on, in onboarding or in
 * Settings, and then at most once a day ({@link UpdatePolicy}).
 *
 * <p>Only finding out. "Update" opens the release page, and the user installs the APK the way
 * they installed this one. No download and no install permission, by @parawanderer's choice.
 *
 * <p>The fork publishes its Android builds as GitHub prereleases.
 */
public final class UpdateCheck {

    private static final String REPOSITORY = "markgeejw/OpenTagViewer";
    public static final String RELEASES_URL =
            "https://api.github.com/repos/" + REPOSITORY + "/releases?per_page=30";
    private static final String RELEASE_PAGES = "https://github.com/" + REPOSITORY + "/releases/tag/";

    private static final String BASE = "\\d{1,9}(?:\\.\\d{1,9})*";
    private static final String REVISION = "-kaegr\\.([1-9]\\d?)";
    private static final Pattern APP_TAG = Pattern.compile("v(" + BASE + REVISION + ")");
    private static final Pattern VERSION = Pattern.compile("(" + BASE + ")(?:" + REVISION + ")?(?:-debug)?");
    private static final int TIMEOUT_MS = 15_000;

    /** A published app release: its version, and where to read about and download it. */
    @Value
    public static class Release {
        String version;
        String pageUrl;
    }

    private final String url;

    public UpdateCheck() {
        this(RELEASES_URL);
    }

    /** For UpdateCheckTest, which serves the list from a local socket. */
    UpdateCheck(final String url) {
        this.url = url;
    }

    /** The newest published app release, or empty if GitHub lists none. */
    public Optional<Release> newest() throws IOException {
        final HttpURLConnection connection = (HttpURLConnection) new URL(this.url).openConnection();
        try {
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            // GitHub refuses API requests that carry no User-Agent. A generic one: this is the
            // app asking, and nothing about the user belongs in it.
            connection.setRequestProperty("User-Agent", "OpenTagViewer-update-check");
            final int status = connection.getResponseCode();
            if (status >= 400) {
                throw new IOException("GitHub answered HTTP " + status + " for the releases list");
            }
            try (InputStream in = connection.getInputStream()) {
                return newestIn(readAll(in));
            }
        } finally {
            connection.disconnect();
        }
    }

    /** The newest app release in a releases-list answer. */
    static Optional<Release> newestIn(final String json) throws IOException {
        final JsonNode releases = new ObjectMapper().readTree(json);
        Release newest = null;
        if (releases == null || !releases.isArray()) {
            return Optional.empty();
        }
        for (final JsonNode release : releases) {
            if (release.path("draft").asBoolean(false)) {
                continue;
            }
            final Matcher tag = APP_TAG.matcher(release.path("tag_name").asText(""));
            final String page = release.path("html_url").asText("");
            if (!tag.matches() || !page.equals(RELEASE_PAGES + tag.group())) {
                continue;
            }
            if (newest == null || isNewer(tag.group(1), newest.getVersion())) {
                newest = new Release(tag.group(1), page);
            }
        }
        return Optional.ofNullable(newest);
    }

    public static boolean isNewer(final String candidate, final String installed) {
        final Matcher theirs = VERSION.matcher(candidate == null ? "" : candidate);
        final Matcher ours = VERSION.matcher(installed == null ? "" : installed);
        if (!theirs.matches() || !ours.matches()) {
            return false;
        }
        final int upstream = compare(theirs.group(1), ours.group(1));
        return upstream != 0 ? upstream > 0 : revision(theirs) > revision(ours);
    }

    private static int revision(final Matcher version) {
        return version.group(2) == null ? 0 : Integer.parseInt(version.group(2));
    }

    /** Dotted numbers, part by part; a missing part is 0, so 1.1 equals 1.1.0. */
    static int compare(final String a, final String b) {
        final String[] left = a.split("\\.");
        final String[] right = b.split("\\.");
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            final long l = i < left.length ? Long.parseLong(left[i]) : 0;
            final long r = i < right.length ? Long.parseLong(right[i]) : 0;
            if (l != r) {
                return Long.compare(l, r);
            }
        }
        return 0;
    }

    private static String readAll(final InputStream in) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
