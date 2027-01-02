import { ImagePlusIcon, Trash2Icon } from "lucide-react";
import { type ReactNode, type RefObject, useId, useRef, useState } from "react";

import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Textarea } from "@/components/ui/textarea";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { hasText } from "@/lib/text";
import {
	figureDescription,
	figureName,
	insertBlock,
	MAX_GUIDE_FIGURES,
	MAX_GUIDE_LENGTH,
	withoutFigure,
} from "@/modules/learning/entry/page-pictures";
import { PracticeVisual } from "@/modules/learning/entry/PracticeVisual";
import { SvgFileInput } from "@/modules/learning/entry/SvgFileInput";
import { EntryPageMarkdown } from "./EntryPageMarkdown";

import { MAX_NAME_LENGTH, MAX_SUMMARY_LENGTH } from "./entry-limits";
import {
	type EntryErrors,
	entryFieldId,
	type EntryFieldsProps,
	type EditableText,
	PICTURE_PLACEHOLDER,
} from "./entry-text";

export type EntryPageView = "write" | "preview";

const NO_ERRORS: EntryErrors = {};

export interface EntryTextEditorProps {
	/** Base for the ids of the controls: `entryFieldId`. Set it to lead a message to a field. */
	id?: string;
	/** The text being written. A page without text is `null`. */
	value: EditableText;
	onChange: (value: EditableText) => void;
	/**
	 * Which tab of the page shows. Controlled, so a refused save can bring the text back into view
	 * before it moves the focus there.
	 */
	view: EntryPageView;
	onViewChange: (view: EntryPageView) => void;
	/** Why the text cannot be saved, beside its field. */
	errors?: EntryErrors;
	/** The fields that only this kind of entry has, between the summary and the page. */
	fields?: ((props: EntryFieldsProps) => ReactNode) | undefined;
	placeCanStay?: boolean;
	/** The words are elsewhere, so the text has no page and no pictures. */
	withoutPage?: boolean;
}

/**
 * The text of an entry: its name, its summary, the fields of its kind, and its page in Markdown with
 * up to four SVG pictures. Adding a picture writes its line at the cursor, and removing a picture takes its
 * lines out of the page, so the page and the pictures cannot drift apart.
 */
export function EntryTextEditor({
	id,
	value,
	onChange,
	view,
	onViewChange,
	errors = NO_ERRORS,
	fields,
	placeCanStay = false,
	withoutPage = false,
}: EntryTextEditorProps) {
	// Where the admin last left the cursor in the page. Unset until then, so a picture added to a page
	// that nobody has clicked into goes to the end and not to the top.
	const cursor = useRef<number>(undefined);
	const pictures = useRef<HTMLDivElement>(null);
	const [pictureError, setPictureError] = useState<string>();
	const generatedId = useId();
	const base = id ?? generatedId;
	const page = value.page ?? "";
	const full = value.pictures.length >= MAX_GUIDE_FIGURES;

	const addPicture = (svg: string, uploadedName: string) => {
		const taken = value.pictures.map(({ fileName }) => fileName.replace(/\.svg$/u, ""));
		const fileName = `${figureName(uploadedName, taken)}.svg`;
		const line = `![${PICTURE_PLACEHOLDER}](${fileName})`;
		// Removing a picture shortens the page under a cursor that stayed where it was.
		const at = Math.min(cursor.current ?? page.length, page.length);
		const next = insertBlock(page, line, at);
		// The text box stops the admin at the limit, and a line written for the admin must stop there too.
		if (next.length > MAX_GUIDE_LENGTH) {
			setPictureError(
				`The page has no room for the line of “${uploadedName}”. Shorten the page, then add the picture again.`,
			);
			return;
		}
		// After the new line, so a second picture follows the first and does not land above it.
		cursor.current = next.indexOf(line, at) + line.length;
		onChange({ ...value, page: next, pictures: [...value.pictures, { fileName, svg }] });
	};

	const removePicture = (fileName: string) => {
		const next = withoutFigure(page, fileName);
		onChange({
			...value,
			page: hasText(next) ? next : null,
			pictures: value.pictures.filter((picture) => picture.fileName !== fileName),
		});
	};

	return (
		<div className="flex flex-col gap-6">
			<Field invalid={hasText(errors.name)}>
				<FieldLabel>Name</FieldLabel>
				<Input
					id={entryFieldId(base, "name")}
					ref={(control) => control?.setCustomValidity(errors.name ?? "")}
					value={value.name}
					onChange={(event) => onChange({ ...value, name: event.target.value })}
					maxLength={MAX_NAME_LENGTH}
					required
				/>
				{hasText(errors.name) && <FieldError match>{errors.name}</FieldError>}
			</Field>

			<Field invalid={hasText(errors.summary)}>
				<FieldLabel>Summary</FieldLabel>
				<Textarea
					id={entryFieldId(base, "summary")}
					ref={(control) => control?.setCustomValidity(errors.summary ?? "")}
					value={value.summary}
					onChange={(event) => onChange({ ...value, summary: event.target.value })}
					maxLength={MAX_SUMMARY_LENGTH}
					className="min-h-20"
				/>
				<FieldDescription>
					One or two sentences. Members read them in the list of Learning.
				</FieldDescription>
				{hasText(errors.summary) && <FieldError match>{errors.summary}</FieldError>}
			</Field>

			{fields?.({ id: base, value, onChange, errors, placeCanStay })}

			{!withoutPage && (
				<>
					<Field invalid={hasText(errors.page)}>
						<Tabs
							value={view}
							onValueChange={(next) => onViewChange(next === "preview" ? "preview" : "write")}
						>
							<div className="flex flex-wrap items-center justify-between gap-2">
								<FieldLabel>Page</FieldLabel>
								<TabsList aria-label="Page view">
									<TabsTrigger value="write">Write</TabsTrigger>
									<TabsTrigger value="preview">Preview</TabsTrigger>
								</TabsList>
							</div>
							<TabsContent value="write">
								<Textarea
									id={entryFieldId(base, "page")}
									ref={(control) => control?.setCustomValidity(errors.page ?? "")}
									value={page}
									onChange={(event) => {
										cursor.current = event.target.selectionStart;
										onChange({
											...value,
											page: event.target.value === "" ? null : event.target.value,
										});
									}}
									onBlur={(event) => {
										cursor.current = event.currentTarget.selectionStart;
									}}
									className="min-h-72"
									maxLength={MAX_GUIDE_LENGTH}
								/>
							</TabsContent>
							<TabsContent value="preview">
								<div className="rounded-lg border p-4">
									{hasText(page) ? (
										<EntryPageMarkdown page={page} pictures={value.pictures} headingLevel={3} />
									) : (
										<p className="text-muted-foreground">Nothing to preview yet.</p>
									)}
								</div>
							</TabsContent>
						</Tabs>
						<FieldDescription>What members read when they open it, in Markdown.</FieldDescription>
						{hasText(errors.page) && <FieldError match>{errors.page}</FieldError>}
					</Field>

					<div ref={pictures} className="space-y-3">
						<SvgFileInput
							onRead={addPicture}
							onError={setPictureError}
							aria-describedby={`${base}-pictures-description${
								hasText(pictureError) ? ` ${base}-pictures-error` : ""
							}`}
							disabled={full}
						>
							<ImagePlusIcon data-icon="inline-start" aria-hidden />
							Add picture
						</SvgFileInput>
						<FieldDescription id={`${base}-pictures-description`}>
							{full
								? `A page shows at most ${MAX_GUIDE_FIGURES} pictures. Remove one to add another.`
								: `Adds an SVG picture and a line that shows it at the cursor. Replace “${PICTURE_PLACEHOLDER}” with what the picture shows.`}
						</FieldDescription>
						{hasText(pictureError) && (
							<FieldError match role="alert" id={`${base}-pictures-error`}>
								{pictureError}
							</FieldError>
						)}
						{value.pictures.length > 0 && (
							<ul aria-label="Pictures" className="grid gap-3 sm:grid-cols-2">
								{value.pictures.map(({ fileName, svg }) => (
									<PictureRow
										key={fileName}
										fileName={fileName}
										svg={svg}
										description={figureDescription(page, fileName)}
										pictures={pictures}
										onRemove={() => removePicture(fileName)}
									/>
								))}
							</ul>
						)}
					</div>
				</>
			)}
		</div>
	);
}

function PictureRow({
	fileName,
	svg,
	description,
	pictures,
	onRemove,
}: {
	fileName: string;
	svg: string;
	description: string | undefined;
	/** The region with "Add picture" first: it takes the focus when this row goes. */
	pictures: RefObject<HTMLElement | null>;
	onRemove: () => void;
}) {
	const keepFocusOnPictures = useFocusOnLeave(
		() => pictures.current?.querySelector("button") ?? null,
	);
	return (
		<li className="flex min-w-0 items-start gap-3 rounded-lg border p-2">
			<PracticeVisual
				svg={svg}
				alt={description ?? `Picture ${fileName}`}
				className="w-28 shrink-0"
			/>
			<div className="min-w-0 flex-1 space-y-1">
				<p className="truncate font-mono text-xs">{fileName}</p>
				<Button
					ref={keepFocusOnPictures}
					type="button"
					variant="quiet"
					size="sm"
					aria-label={`Remove picture ${fileName}`}
					onClick={onRemove}
				>
					<Trash2Icon data-icon="inline-start" aria-hidden />
					Remove
				</Button>
			</div>
		</li>
	);
}
