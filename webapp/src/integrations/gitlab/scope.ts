import { Mark as GitLabIcon } from "@/integrations/gitlab/components/Mark";
import { setupGlyph } from "@/integrations/setup-glyph";

const load = async () => import("./artwork");

export const ProjectIcon = setupGlyph(GitLabIcon, load, "gitlab.project");
export const GroupIcon = setupGlyph(GitLabIcon, load, "scm.group");
