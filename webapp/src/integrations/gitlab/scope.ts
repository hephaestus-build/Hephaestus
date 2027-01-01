import { setupGlyph } from "@/domain/integrations/setup-glyph";
import { Mark as GitLabIcon } from "@/integrations/gitlab/components/Mark";

const load = async () => import("./artwork");

export const ProjectIcon = setupGlyph(GitLabIcon, load, "gitlab.project");
