import { GitHubIcon } from "@/components/icons/brand";
import { setupGlyph } from "@/integrations/setup-glyph";

const load = async () => import("./artwork");

export const RepositoryIcon = setupGlyph(GitHubIcon, load, "scm.repository");
