import { Trash2Icon, UploadIcon } from "lucide-react";
import { useId, useState } from "react";

import { cn } from "cn";
import type { PracticeVisual as PracticeVisualValue } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import { PracticeVisual } from "@/domain/learning/PracticeVisual";
import { hasText } from "@/lib/text";

import { MAX_SVG_SIZE, MAX_VISUAL_ALT_LENGTH } from "@/domain/learning/page-pictures";
import { SvgFileInput } from "@/domain/learning/SvgFileInput";
import { hasVisual, NO_VISUAL } from "./practice-guidance-draft";

export interface PracticeVisualEditorProps {
	/** The visual being written. An empty `svg` means the practice has no visual. */
	value: PracticeVisualValue;
	onChange: (value: PracticeVisualValue) => void;
	/** Why the markup cannot be saved, beside the markup. */
	svgError?: string;
	/** Why the description cannot be saved, beside the description. */
	altError?: string;
}

/**
 * The practice's one picture: SVG markup, uploaded or pasted, and its description. Once there is
 * markup, the picture shows in the light and the dark theme side by side, because a picture that
 * reads in one theme can lose its lines in the other.
 */
export function PracticeVisualEditor({
	value,
	onChange,
	svgError,
	altError,
}: PracticeVisualEditorProps) {
	const [uploadError, setUploadError] = useState<string>();
	// Keys the file input, so the author's own change to the markup drops a file that is still being read.
	const [rewrites, setRewrites] = useState(0);
	const present = hasVisual(value);

	return (
		<FieldSet>
			<FieldLegend>Visual</FieldLegend>
			<FieldDescription>
				Optional. One SVG picture that shows the idea of the practice. Developers see it between Why
				it matters and What good looks like.
			</FieldDescription>

			<div className="flex flex-wrap items-center gap-2">
				<SvgFileInput
					key={rewrites}
					onRead={(svg) => onChange({ ...value, svg })}
					onError={setUploadError}
					aria-describedby={hasText(uploadError) ? "practice-visual-upload-error" : undefined}
				>
					<UploadIcon data-icon="inline-start" aria-hidden />
					Upload SVG
				</SvgFileInput>
				{present && (
					<Button
						type="button"
						variant="quiet"
						size="sm"
						aria-label="Remove visual"
						onClick={() => {
							setUploadError(undefined);
							setRewrites((count) => count + 1);
							onChange(NO_VISUAL);
						}}
					>
						<Trash2Icon data-icon="inline-start" aria-hidden />
						Remove
					</Button>
				)}
			</div>
			{hasText(uploadError) && (
				<FieldError match role="alert" id="practice-visual-upload-error">
					{uploadError}
				</FieldError>
			)}

			<Field invalid={hasText(svgError)}>
				<FieldLabel>SVG markup</FieldLabel>
				<Textarea
					id="practice-visual-svg"
					ref={(control) => control?.setCustomValidity(svgError ?? "")}
					value={value.svg}
					onChange={(event) => {
						setRewrites((count) => count + 1);
						onChange({ ...value, svg: event.target.value });
					}}
					placeholder='<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 640 320">…</svg>'
					className={cn("max-h-48", present ? "min-h-24" : "min-h-12")}
					spellCheck={false}
				/>
				<FieldDescription>
					Upload a file or paste its markup. Use shapes and text only, in {MAX_SVG_SIZE} or less.
				</FieldDescription>
				{hasText(svgError) && <FieldError match>{svgError}</FieldError>}
			</Field>

			{present && (
				<>
					<Field invalid={hasText(altError)}>
						<FieldLabel>Description *</FieldLabel>
						<Textarea
							id="practice-visual-alt"
							ref={(control) => control?.setCustomValidity(altError ?? "")}
							value={value.alt}
							onChange={(event) => onChange({ ...value, alt: event.target.value })}
							placeholder="Say what the picture shows and what it means…"
							className="min-h-16"
							required
							maxLength={MAX_VISUAL_ALT_LENGTH}
						/>
						<FieldDescription>
							Say what the picture shows, for people who cannot see it. Up to{" "}
							{MAX_VISUAL_ALT_LENGTH} characters.
						</FieldDescription>
						{hasText(altError) && <FieldError match>{altError}</FieldError>}
					</Field>
					<PracticeVisualThemePreview visual={value} />
				</>
			)}
		</FieldSet>
	);
}

const PREVIEW_THEMES = [
	{ theme: "light", label: "Light theme" },
	{ theme: "dark", label: "Dark theme" },
] as const;

/**
 * The picture on each theme's own ground. A `light` or `dark` class re-scopes the theme tokens for
 * its subtree, so both previews are true whichever theme the page is in.
 */
function PracticeVisualThemePreview({ visual }: { visual: PracticeVisualValue }) {
	const id = useId();
	return (
		<section aria-label="Preview" className="grid gap-3 sm:grid-cols-2">
			{PREVIEW_THEMES.map(({ theme, label }) => (
				<figure
					key={theme}
					aria-labelledby={`${id}-${theme}`}
					className={cn(
						theme,
						"flex flex-col gap-2 rounded-lg border bg-background p-3 text-foreground",
					)}
				>
					<figcaption id={`${id}-${theme}`} className="text-xs text-muted-foreground">
						{label}
					</figcaption>
					<PracticeVisual
						svg={visual.svg}
						alt={hasText(visual.alt) ? visual.alt : "The visual, with no description yet"}
					/>
				</figure>
			))}
		</section>
	);
}
