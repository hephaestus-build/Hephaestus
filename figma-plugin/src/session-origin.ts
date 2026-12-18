// The build sets the origin of the instance it targets, the one origin its manifest allows. Both Figma threads use it.
declare const HEPHAESTUS_PLUGIN_ORIGIN: string;

export const HEPHAESTUS_ORIGIN = HEPHAESTUS_PLUGIN_ORIGIN;
export const NOTICE_LINK = `${HEPHAESTUS_ORIGIN}/consent`;
