import { useId, useState } from "react";
import { Button } from "@/components/ui/button";
import {
	Field,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { setupForName } from "@/domain/integrations/setup";

const { scopeInput } = setupForName("Figma");
if (!scopeInput) {
	throw new Error("Missing file selection settings");
}
const { parse: selectionScope, format: scopeText } = scopeInput;

export type SelectionCheck =
	| { status: "idle" }
	| { status: "checking" }
	| { status: "error"; message: string }
	| {
			status: "checked";
			scope: string;
			name: string;
			files: number;
			pending?: boolean;
			error?: string;
	  };

interface Props {
	/** The choice that the form starts from, when a confirmation of the sign-in interrupted it. */
	initial?: { scope: string; workspaceVisible: boolean };
	check: SelectionCheck;
	onCheck: (scope: string) => void;
	onChange: () => void;
	onInclude: (scope: string, workspaceVisible: boolean) => void;
}

export function FileSelection({ initial, check, onCheck, onChange, onInclude }: Props) {
	const id = useId();
	const [value, setValue] = useState(initial ? scopeText(initial.scope) : "");
	const [audience, setAudience] = useState<"workspace" | "members">(
		initial?.workspaceVisible === false ? "members" : "workspace",
	);
	const scope = selectionScope(value);
	const [submitted, setSubmitted] = useState(false);
	const invalid = submitted && scope === undefined;
	const result = check.status === "checked" && check.scope === scope ? check : undefined;
	const pending = check.status === "checking" || result?.pending === true;
	return (
		<form
			onSubmit={(event) => {
				event.preventDefault();
				setSubmitted(true);
				if (scope !== undefined && !pending) {
					onCheck(scope);
				}
			}}
		>
			<FieldGroup>
				<Field data-invalid={invalid || undefined}>
					<FieldLabel htmlFor={id}>Figma link or folder ID</FieldLabel>
					<Input
						id={id}
						value={value}
						maxLength={4096}
						disabled={pending}
						aria-invalid={invalid}
						onValueChange={(next) => {
							setValue(next);
							setSubmitted(false);
							onChange();
						}}
					/>
					<FieldDescription>
						A frame link includes the whole file. A folder includes its files and skips subfolders.
					</FieldDescription>
					{invalid && (
						<FieldError match>
							Paste a Figma file or FigJam board link, or enter a numeric folder ID.
						</FieldError>
					)}
					{check.status === "error" && <FieldError match>{check.message}</FieldError>}
				</Field>
				{!result && (
					<Button
						className="self-start"
						type="submit"
						variant="outline"
						pending={check.status === "checking"}
					>
						Check files
					</Button>
				)}
				{result && (
					<>
						<p role="status">
							{result.name} · {result.files} {result.files === 1 ? "file" : "files"}
						</p>
						{result.files === 0 ? (
							<FieldDescription>
								Choose a folder with files this Figma account can open.
							</FieldDescription>
						) : (
							<>
								<FieldSet>
									<FieldLegend>Who can see these files?</FieldLegend>
									<RadioGroup
										aria-label="File access"
										value={audience}
										onValueChange={setAudience}
										disabled={result.pending}
									>
										<Field orientation="horizontal">
											<RadioGroupItem id={`${id}-workspace`} value="workspace" />
											<FieldLabel htmlFor={`${id}-workspace`}>
												Everyone in this workspace
											</FieldLabel>
										</Field>
										<FieldDescription>
											Members can read the designs and comments here even without Figma access. For
											a shared reply or Review elsewhere, Hephaestus must confirm that every reader
											is a workspace member who can see these files. That excludes public
											repositories, Slack channels with guests or external members, and places with
											unknown readers. The other tool still controls who can read the original work.
										</FieldDescription>
										<Field orientation="horizontal">
											<RadioGroupItem id={`${id}-members`} value="members" />
											<FieldLabel htmlFor={`${id}-members`}>
												Only members with confirmed Figma access
											</FieldLabel>
										</Field>
										<FieldDescription>
											Members can open each confirmed file in Work and ask about it privately.
											Shared Reviews skip it.
										</FieldDescription>
									</RadioGroup>
								</FieldSet>
								{result.error !== undefined && <FieldError match>{result.error}</FieldError>}
								<Button
									type="button"
									className="self-start"
									pending={result.pending}
									onClick={() => onInclude(result.scope, audience === "workspace")}
								>
									{result.scope.startsWith("file:") ? "Include file" : "Include folder"}
								</Button>
							</>
						)}
					</>
				)}
			</FieldGroup>
		</form>
	);
}
