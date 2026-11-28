/**
 * Whether the docs of `release` carry the notice that 1.0 is in release candidates. The site root is built from the
 * release's tag, so the notice has to follow the tag: an edit on `main` never reaches a published release's docs.
 */
export const showsCandidateNotice = (release: string): boolean => release.startsWith("v1.0.0-rc.");
