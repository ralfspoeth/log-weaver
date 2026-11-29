package io.github.ralfspoeth.log.weaver.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * The changelog names the release being cut, checked at the one moment it can
 * still be fixed.
 *
 * <p>{@code maven-release-plugin} edits the pom, commits, tags and pushes, and
 * it never looks at {@code CHANGELOG.md}. So nothing stands between a release
 * and a changelog that still says {@code [Unreleased]} - and nothing did:
 * {@code [1.1]} went out without its link reference, which is the small version
 * of the same miss.
 *
 * <h4>Why this moment works</h4>
 * <p>{@code release:prepare} rewrites {@code <revision>} from
 * {@code 1.2-SNAPSHOT} to {@code 1.2}, runs {@code clean verify} against that,
 * and only then commits and tags. A test that reads the property therefore sees
 * the release version exactly when the gate matters, and a snapshot every other
 * time - which is why everything here but the first test is skipped during
 * ordinary development, when {@code [Unreleased]} is the correct heading.
 *
 * <p>A consequence worth expecting: checking out a tag from before this test
 * existed and building it may fail here, because some of those releases really
 * were cut with a heading or a link that did not match. The test is reporting
 * the truth about them rather than misfiring.
 *
 * <h4>What it does not check</h4>
 * <p>That the date is today's. A release prepared on the day after the
 * changelog was written is normal and not a mistake; what matters is that a
 * date is there and is a date. Nor does it read the entries - a section can say
 * the wrong thing in perfectly good shape, and no test is going to catch that.
 *
 * <p>Here in {@code log-weaver-core} rather than at the root, which is
 * {@code packaging: pom} and runs no tests. Surefire's working directory is the
 * module, so the two documents are one level up.
 */
class ReleaseReadinessTest {

    private static final Path ROOT = Path.of("..");

    /** CI-friendly versioning: the version lives in a property, not in {@code <version>} */
    private static final Pattern REVISION = Pattern.compile("<revision>([^<]+)</revision>");

    /**
     * The newest section heading, in this project's Keep a Changelog shape:
     * {@code ## [1.2] — 2026-11-29}, or {@code ## [Unreleased]} between
     * releases. The em dash is written as an escape so that the test does not
     * depend on how this file happens to be encoded.
     */
    private static final Pattern FIRST_HEADING = Pattern.compile(
            "^## \\[([^]]+)](?:\\s*\\u2014\\s*(\\d{4}-\\d{2}-\\d{2}))?\\s*$",
            Pattern.MULTILINE);

    /** a version, or a snapshot of one: what {@code <revision>} may say */
    private static final Pattern SHAPE = Pattern.compile("\\d+\\.\\d+(\\.\\d+)?(-SNAPSHOT)?");

    private static String revision() throws IOException {
        var pom = REVISION.matcher(Files.readString(ROOT.resolve("pom.xml")));
        assertTrue(pom.find(), "no <revision> in the root pom");
        return pom.group(1);
    }

    private static String changelog() throws IOException {
        return Files.readString(ROOT.resolve("CHANGELOG.md"));
    }

    /**
     * The one test here that always runs, and it checks the gate rather than
     * the release.
     *
     * <p>The others are skipped on every ordinary build, which is correct and
     * is also the problem: a skip looks exactly like a test that has quietly
     * stopped working, and nobody reads three skips as a warning. If
     * {@code <revision>} moved, or the changelog's headings changed shape, the
     * gate would skip forever while releases went out unchecked - which is the
     * failure it exists to prevent, one level up.
     */
    @Test
    void theGateCanFindEverythingItChecks() throws IOException {
        var pom = REVISION.matcher(Files.readString(ROOT.resolve("pom.xml")));
        var heading = FIRST_HEADING.matcher(changelog());

        assertAll(
                () -> assertTrue(pom.find(), "no <revision> in the root pom"),
                () -> assertTrue(SHAPE.matcher(pom.group(1)).matches(),
                        () -> "<revision> is '" + pom.group(1) + "', which is neither a version"
                                + " nor a snapshot of one - so the skips below can no longer"
                                + " tell them apart"),
                () -> assertTrue(heading.find(),
                        "no '## [...]' section in CHANGELOG.md - has the format changed?"),
                () -> assertTrue(
                        "Unreleased".equals(heading.group(1))
                                || SHAPE.matcher(heading.group(1)).matches(),
                        () -> "the newest changelog heading names '" + heading.group(1)
                                + "', which is neither 'Unreleased' nor a version"));
    }

    /**
     * The newest section is this release, not {@code [Unreleased]} and not the
     * release before it, and it carries a date.
     */
    @Test
    void theChangelogNamesThisRelease() throws IOException {
        var version = revision();
        assumeFalse(version.endsWith("-SNAPSHOT"),
                "a snapshot build: '## [Unreleased]' is the correct heading here");

        var heading = FIRST_HEADING.matcher(changelog());
        assertTrue(heading.find(), "no '## [...]' section in CHANGELOG.md");
        assertEquals(version, heading.group(1),
                "the newest changelog section has to name this release. Rename it before "
                        + "release:prepare commits: the plugin does not touch this file, and "
                        + "once the tag is pushed it cannot be fixed");
        assertTrue(heading.group(2) != null && !heading.group(2).isBlank(),
                () -> "'## [" + version + "]' has no date. The shape is"
                        + " '## [" + version + "] — yyyy-mm-dd', with an em dash");
    }

    /** and that section says something */
    @Test
    void theChangelogSectionIsNotEmpty() throws IOException {
        var version = revision();
        assumeFalse(version.endsWith("-SNAPSHOT"), "a snapshot build");

        var changelog = changelog();
        var start = changelog.indexOf("## [" + version + "]");
        // the sibling test is the one that reports a missing section; this one
        // would otherwise fail on a negative index and say nothing useful
        assertTrue(start >= 0, "no '## [" + version + "]' section in CHANGELOG.md");
        var section = changelog.substring(start);
        var next = section.indexOf("\n## ");
        assertTrue((next < 0 ? section : section.substring(0, next)).contains("- "),
                "the section for " + version + " has a heading and no entries");
    }

    /**
     * And the link reference at the foot of the file, which is the half that
     * slipped: {@code [1.1]} has no entry there, so its heading is a dead link
     * in any renderer that resolves them.
     *
     * <p>The tag name is checked too, because it is the one place the
     * changelog and {@code maven-release-plugin} have to agree: the plugin's
     * default {@code tagNameFormat} is the root artifact and the version, so
     * {@code log-weaver-1.2} - and a reference pointing at {@code v1.2} or
     * {@code 1.2} would render a link to nothing.
     */
    @Test
    void theChangelogLinksTheTag() throws IOException {
        var version = revision();
        assumeFalse(version.endsWith("-SNAPSHOT"), "a snapshot build");

        var expected = "[" + version + "]: "
                + "https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-" + version;
        assertTrue(changelog().contains(expected),
                () -> "CHANGELOG.md needs the link reference for this release:\n    " + expected);
    }
}
