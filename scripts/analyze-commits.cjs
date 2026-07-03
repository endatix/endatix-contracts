// Custom semantic-release analyzeCommits step (replaces @semantic-release/commit-analyzer).
//
// Stable releases are cut ONLY when a commit message contains a release keyword —
// anywhere in the message: subject, body, or footer. Word-boundary matching, so
// e.g. "release-fixture" does not trigger "release-fix".
//
//   release-major → major    release-feat → minor    release-fix → patch
//
// The highest bump across all commits in the push wins. Commits without a keyword
// (including plain feat:/fix:/feat!:) trigger no stable release — the workflow
// publishes a canary build instead (see .github/workflows/ci.yml).
//
// Release notes are unaffected: @semantic-release/release-notes-generator still
// runs with the conventionalcommits preset, so keep writing conventional commits.

const KEYWORDS = [
  { pattern: /\brelease-major\b/, type: "major", rank: 3 },
  { pattern: /\brelease-feat\b/, type: "minor", rank: 2 },
  { pattern: /\brelease-fix\b/, type: "patch", rank: 1 },
];

function analyzeCommits(pluginConfig, context) {
  const { commits, logger } = context;
  let best = null;

  for (const commit of commits) {
    const match = KEYWORDS.find(({ pattern }) => pattern.test(commit.message));
    if (match) {
      logger.log(
        "Commit %s contains %s → %s release",
        (commit.commit && commit.commit.short) || "?",
        match.pattern.source,
        match.type,
      );
      if (!best || match.rank > best.rank) {
        best = match;
      }
    }
  }

  if (best) {
    logger.log("Release type: %s", best.type);
    return best.type;
  }
  logger.log("No release keyword found — no stable release (canary will publish instead)");
  return null;
}

module.exports = { analyzeCommits };
