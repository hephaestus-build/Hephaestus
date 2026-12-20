import { InlineLink } from "@/components/common/InlineLink";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Card, CardContent } from "@/components/ui/card";
import { getInitials } from "@/lib/avatar";
import { hasText } from "@/lib/text";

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
				<Avatar size="lg" aria-hidden="true">
					{hasText(projectManager.avatarUrl) && (
						<AvatarImage src={projectManager.avatarUrl} alt="" />
					)}
					<AvatarFallback>{getInitials(projectManager.name, projectManager.login)}</AvatarFallback>
				</Avatar>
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
