import { Link } from "@tanstack/react-router";
import { Check, ExternalLink, X } from "lucide-react";
import { AccountRef } from "@/integrations/items/AccountRef";

import type { GitHubInstallation } from "@/api/types.gen";
import { setupSource } from "@/areas/connections/lib/settings";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { useWorkGlyph } from "@/integrations/registry";
import { asDate, formatDate } from "@/lib/dates";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

export interface AdminGitHubInstallationsTableProps {
	installations: GitHubInstallation[];
	state: RetainedReadState;
	/** Installations with a decision on its way to the server. Their actions wait for it. */
	deciding: ReadonlySet<number>;
	onAdopt: (installation: GitHubInstallation) => void;
	onDecline: (installation: GitHubInstallation) => void;
}

const GitHubIcon = setupSource("GITHUB").mark;

type InstallationStatus = GitHubInstallation["status"];

/** The one home of each status in words, keyed on the wire's enum so a new status fails the build here. */
const STATUS_LABELS: Record<InstallationStatus, string> = {
	PENDING: "Waiting",
	DECLINED: "Declined",
	ADOPTED: "Adopted",
};

const WAITING_LABELS: Record<NonNullable<GitHubInstallation["waitsFor"]>, string> = {
	APPROVAL: "Waiting for approval",
	CONNECTION: "Waiting for a connection",
	DELETION: "Waiting for a deletion",
};

function statusLabel({ status, waitsFor }: GitHubInstallation): string {
	return waitsFor === undefined ? STATUS_LABELS[status] : WAITING_LABELS[waitsFor];
}

const STATUS_VARIANTS: Record<InstallationStatus, "outline" | "secondary" | "destructive"> = {
	PENDING: "outline",
	DECLINED: "destructive",
	ADOPTED: "secondary",
};

const ACCOUNT_TYPE_LABELS: Record<GitHubInstallation["accountType"], string> = {
	USER: "Personal account",
	ORGANIZATION: "Organization",
};

function AccountType({ type }: { type: GitHubInstallation["accountType"] }) {
	const Icon = useWorkGlyph(type === "ORGANIZATION" ? "scm.organization" : "scm.account", "GITHUB");
	return (
		<span className="inline-flex items-center gap-1.5">
			<Icon aria-hidden className="size-4 shrink-0" />
			{ACCOUNT_TYPE_LABELS[type]}
		</span>
	);
}

/**
 * A personal account's login is removed when its adopted workspace is deleted or the person is erased. The record
 * stays, so the row still says what it was.
 */
function accountOf(installation: GitHubInstallation): string {
	return installation.accountLogin ?? "Removed personal account";
}

function formatDay(value: Date | undefined): string {
	const date = asDate(value);
	return date ? formatDate(date) : "–";
}

const SKELETON_COLUMNS = ["w-32", "w-24", "w-24", "w-20", "w-20", null];

function InstallationsTableHeader() {
	return (
		<TableHeader>
			<TableRow>
				<TableHead scope="col">GitHub account</TableHead>
				<TableHead scope="col">Account type</TableHead>
				<TableHead scope="col">Status</TableHead>
				<TableHead scope="col">Installed</TableHead>
				<TableHead scope="col">Decided</TableHead>
				<TableHead scope="col" className="text-end">
					<span className="sr-only">Actions</span>
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

interface InstallationActionsProps {
	installation: GitHubInstallation;
	deciding: boolean;
	onAdopt: () => void;
	onDecline: () => void;
}

function InstallationActions({
	installation,
	deciding,
	onAdopt,
	onDecline,
}: InstallationActionsProps) {
	const login = accountOf(installation);
	if (installation.status === "ADOPTED") {
		const slug = installation.workspaceSlug;
		return slug === undefined ? (
			<span className="text-sm text-muted-foreground">Workspace deleted</span>
		) : (
			<Link
				to="/w/$workspaceSlug"
				params={{ workspaceSlug: slug }}
				aria-label={`Open workspace for ${login}`}
				className={buttonVariants({ variant: "outline", size: "sm" })}
			>
				<ExternalLink aria-hidden />
				Open workspace
			</Link>
		);
	}
	return (
		<div className="flex justify-end gap-2">
			{/* The server refuses an adoption until the deletion ends. */}
			{installation.waitsFor !== "DELETION" && (
				<Button
					size="sm"
					disabled={deciding}
					aria-label={`Adopt the installation on ${login}`}
					onClick={onAdopt}
				>
					<Check aria-hidden />
					Adopt
				</Button>
			)}
			{installation.status === "PENDING" && (
				<Button
					variant="outline"
					size="sm"
					disabled={deciding}
					aria-label={`Decline the installation on ${login}`}
					onClick={onDecline}
				>
					<X aria-hidden />
					Decline
				</Button>
			)}
		</div>
	);
}

/**
 * GitHub App installations that an instance admin decides on. Adopting one creates its workspace, with the
 * admin as its owner, or continues the workspace that the account already has. A declined installation stays
 * listed, so it can still be adopted.
 */
export function AdminGitHubInstallationsTable({
	installations,
	state,
	deciding,
	onAdopt,
	onDecline,
}: AdminGitHubInstallationsTableProps) {
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load GitHub installations" {...state} />;
	}
	if (state.status === "loading") {
		return (
			<Table aria-busy bordered aria-label="GitHub installations">
				<InstallationsTableHeader />
				<TableSkeleton columns={SKELETON_COLUMNS} />
			</Table>
		);
	}
	const { refreshFailure } = state;
	const refreshAlert = refreshFailure !== undefined && (
		<QueryErrorAlert title="These installations may be out of date" {...refreshFailure} />
	);
	if (installations.length === 0) {
		return (
			<>
				{refreshAlert}
				<EmptyState
					icon={GitHubIcon && <GitHubIcon aria-hidden />}
					title="No GitHub App installations yet"
				/>
			</>
		);
	}

	return (
		<>
			{refreshAlert}
			<Table bordered aria-label="GitHub installations">
				<InstallationsTableHeader />
				<TableBody>
					{installations.map((installation) => (
						<TableRow
							key={installation.installationId}
							aria-busy={deciding.has(installation.installationId) || undefined}
						>
							<TableHead scope="row" variant="body" className="min-w-36 align-middle wrap-anywhere">
								{installation.accountLogin === undefined ? (
									accountOf(installation)
								) : (
									<AccountRef
										provider="GITHUB"
										kind={installation.accountType === "ORGANIZATION" ? "organization" : "person"}
										name={installation.accountLogin}
									/>
								)}
								{installation.joinsWorkspace && (
									<p className="text-sm font-normal text-muted-foreground">
										Already has a workspace
									</p>
								)}
							</TableHead>
							<TableCell className="text-muted-foreground">
								<AccountType type={installation.accountType} />
							</TableCell>
							<TableCell>
								<Badge variant={STATUS_VARIANTS[installation.status]}>
									{statusLabel(installation)}
								</Badge>
							</TableCell>
							<TableCell className="text-muted-foreground">
								{formatDay(installation.receivedAt)}
							</TableCell>
							<TableCell className="text-muted-foreground">
								{formatDay(installation.decidedAt)}
							</TableCell>
							<TableCell className="text-end">
								<InstallationActions
									installation={installation}
									deciding={deciding.has(installation.installationId)}
									onAdopt={() => onAdopt(installation)}
									onDecline={() => onDecline(installation)}
								/>
							</TableCell>
						</TableRow>
					))}
				</TableBody>
			</Table>
		</>
	);
}
