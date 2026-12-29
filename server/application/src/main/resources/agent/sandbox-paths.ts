// sandbox-paths.ts — the layout that a sandbox's image gives its run kinds. Its own module, so a kind imports it without
// importing the driver, which imports every kind.

/** The sandbox's /workspace volume, over the image's read-only root. */
export const VOLUME = "/workspace";

/**
 * Pi's working directory and agent directory are on the sandbox's size-limited /workspace volume.
 * A sandbox that received a turn context serves no later attempt. A tool can leave files outside its folder.
 */
export const WORKSPACE = "/workspace/work";
export const AGENT_DIR = "/workspace/.pi";
