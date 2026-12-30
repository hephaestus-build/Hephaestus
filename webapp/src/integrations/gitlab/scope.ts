import { GitLabIcon } from "@/components/icons/brand";
import { setupGlyph } from "@/integrations/setup-glyph";

const load = async () => import("./artwork");

export const ProjectIcon = setupGlyph(GitLabIcon, load, "scm.project");
export const GroupIcon = setupGlyph(GitLabIcon, load, "scm.group");
