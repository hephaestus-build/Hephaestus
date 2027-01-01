import type { PracticeReleaseProposal } from "@/api/types.gen";

type Changes = NonNullable<PracticeReleaseProposal["packageChanges"]>;

function describePackage(value: Changes["before"]) {
	if (!value) {
		return "No package";
	}
	const version = value.version === null ? "" : ` · version ${value.version}`;
	return `${value.key}${version} · ${value.practiceKey}`;
}

/**
 * What changed between two versions of a workflow package: the files added, changed and removed.
 *
 * **Use it** where an admin decides about a new version of a practice.
 * **Not for** the contents of the files: it shows relative paths only.
 */
export function PracticePackageChanges({ changes }: { changes: Changes }) {
	const groups = [
		{ label: "Added", paths: changes.added },
		{ label: "Changed", paths: changes.changed },
		{ label: "Removed", paths: changes.removed },
	];
	return (
		<div className="space-y-1 wrap-anywhere">
			<p>
				<span className="sr-only">From </span>
				{describePackage(changes.before)}
				<span aria-hidden> → </span>
				<span className="sr-only"> to </span>
				{describePackage(changes.after)}
			</p>
			{groups.map(
				({ label, paths }) =>
					paths.length > 0 && (
						<div key={label}>
							<span className="font-medium">{label}</span>
							<ul className="list-disc ps-5">
								{paths.map((path) => (
									<li key={path}>
										<code>{path}</code>
									</li>
								))}
							</ul>
						</div>
					),
			)}
		</div>
	);
}
