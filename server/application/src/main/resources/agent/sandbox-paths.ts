// sandbox-paths.ts — the layout that a sandbox's image gives its run kinds. Its own module, so a kind imports it without
// importing the driver, which imports every kind.

/** The sandbox's /workspace volume, over the image's read-only root. */
export const VOLUME = "/workspace";

/** Where the image keeps the review programs and the Pi SDK. */
export const PI_SDK = "/opt/pi-sdk";

/**
 * Where a kind works: Pi's working directory and its agent directory. Both are on the sandbox's /workspace volume, which
 * lasts as long as the sandbox, so a conversation keeps its files from one turn to the next. A sandbox that received a
 * repository through a fetch or a load serves no later run: the server takes it back at the next claim. The kind creates
 * them; the volume's size limit bounds them.
 */
export const WORKSPACE = "/workspace/work";
export const AGENT_DIR = "/workspace/.pi";

/**
 * Where a review program that crashes records why, for the review kind to send with the run's end. A fixed path on the
 * sandbox's /tmp volume: the programs run with their own TMPDIR, the kind with none.
 */
export const PROGRAM_FAILURE = "/tmp/hephaestus-program-failure";
