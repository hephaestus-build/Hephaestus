import { PersonAvatar } from "@/components/ui/avatar";
import { Card, CardContent } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";

export interface ProjectManager {
	id: number;
	login: string;
	avatarUrl: string;
	name: string;
	title: string;
	websiteUrl: string;
}

interface ProjectManagerCardProps {
	projectManager: ProjectManager;
}

export function ProjectManagerCard({ projectManager }: ProjectManagerCardProps) {
	return (
		<Card>
			<CardContent className="flex items-start gap-4">
				<PersonAvatar size="lg" person={projectManager} />
				<p className="min-w-0 text-muted-foreground">
					<strong className="text-foreground">{projectManager.name}</strong> —{" "}
					{projectManager.title}.{" "}
					<InlineLink href={projectManager.websiteUrl} external>
						Profile at TUM
					</InlineLink>
				</p>
			</CardContent>
		</Card>
	);
}
