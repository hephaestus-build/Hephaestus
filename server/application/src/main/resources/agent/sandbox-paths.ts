// sandbox-paths.ts — the layout that a sandbox's image gives its run kinds. Its own module, so a kind imports it without
// importing the driver, which imports every kind.

/** The sandbox's /workspace volume, over the image's read-only root. */
export const VOLUME = "/workspace";

/** Where the image keeps the review programs and the Pi SDK. */
export const PI_SDK = "/opt/pi-sdk";

/**
 * Pi's working directory and agent directory are on the sandbox's size-limited /workspace volume.
 * A sandbox that received a turn context serves no later attempt. A tool can leave files outside its folder.
 */
export const WORKSPACE = "/workspace/work";
export const AGENT_DIR = "/workspace/.pi";

/**
 * Where a review program that crashes records why, for the review kind to send with the run's end. A fixed path on the
 * sandbox's /tmp volume: the programs run with their own TMPDIR, the kind with none.
 */
export const PROGRAM_FAILURE = "/tmp/hephaestus-program-failure";
