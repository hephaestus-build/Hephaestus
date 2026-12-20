import { AlertCircle } from "lucide-react";

import { type Contributor, ContributorGrid } from "@/components/common/ContributorGrid";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

interface ContributorSectionProps {
	contributors: Contributor[];
	loading: boolean;
	isError: boolean;
}

export function ContributorSection({ contributors, loading, isError }: ContributorSectionProps) {
	return (
		<div className="space-y-4">
			<p className="text-muted-foreground">
				<strong className="text-foreground">Contributors</strong> — students, researchers and
				open-source contributors have built Hephaestus.
			</p>
			{(loading || contributors.length > 0) && (
				<ContributorGrid contributors={contributors} loading={loading} layout="comfortable" />
			)}
			{isError && (
				<Alert variant="destructive">
					<AlertCircle aria-hidden />
					<AlertTitle>We could not load the contributor list</AlertTitle>
					<AlertDescription>Reload the page to try again.</AlertDescription>
				</Alert>
			)}
		</div>
	);
}
