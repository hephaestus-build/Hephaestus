/**
 * The version of every string in `consent-wording.tsx`. This bundle is the archive: what an account
 * accepted is whichever release published the version on their ledger row.
 * `ConsentService.WORDING_VERSION` holds the version currently shown for new decisions.
 *
 * The consent page refuses to render the form when the server reports a different one, and the
 * settings switch submits this one, because words on screen that the server does not know cannot
 * be truthfully accepted. Change any string in `consent-wording.tsx`, or the strings of the consent
 * page and the research section in User settings, and this moves, in the same commit as the server's.
 *
 * It has a file of its own because the mock account of the web tests reads it, and `consent-wording.tsx`
 * loads the icons and the router.
 */
export const WORDING_VERSION = "2026-10-31";
