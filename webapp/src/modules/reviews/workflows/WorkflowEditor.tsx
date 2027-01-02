import { history, historyKeymap } from "@codemirror/commands";
import { javascript } from "@codemirror/lang-javascript";
import { defaultHighlightStyle, syntaxHighlighting } from "@codemirror/language";
import { unifiedMergeView } from "@codemirror/merge";
import { EditorState, StateEffect, StateField } from "@codemirror/state";
import {
	Decoration,
	type DecorationSet,
	WidgetType,
	EditorView,
	keymap,
	highlightActiveLine,
	lineNumbers,
} from "@codemirror/view";
import { useEffect, useEffectEvent, useRef } from "react";

class LineError extends WidgetType {
	readonly text: string;
	constructor(text: string) {
		super();
		this.text = text;
	}

	override toDOM() {
		const message = document.createElement("div");
		message.setAttribute("role", "alert");
		message.className = "px-2 text-destructive whitespace-normal";
		message.textContent = this.text;
		return message;
	}
}

const markError = StateEffect.define<DecorationSet>();
const errors = StateField.define<DecorationSet>({
	create: () => Decoration.none,
	update(value, change) {
		if (change.docChanged) {
			return Decoration.none;
		}
		return change.effects.find((effect) => effect.is(markError))?.value ?? value;
	},
	provide: (field) => EditorView.decorations.from(field),
});

export interface WorkflowEditorProps {
	diagnostic?: { line: number; message: string };
	source: string;
	original?: string;
	selection?: { line: number };
	onLine?: (line: number) => void;
	onEdit?: (source: string) => void;
}

export function WorkflowEditor({
	source,
	original,
	selection,
	diagnostic,
	onLine,
	onEdit,
}: WorkflowEditorProps) {
	const parent = useRef<HTMLDivElement>(null);
	const editor = useRef<EditorView>(null);
	const changed = useEffectEvent((text: string) => onEdit?.(text));
	const moved = useEffectEvent((line: number) => onLine?.(line));
	const editable = onEdit !== undefined;
	useEffect(() => {
		if (!parent.current) {
			return;
		}
		const view = new EditorView({
			parent: parent.current,
			doc: source,
			extensions: [
				EditorState.readOnly.of(!editable),
				EditorView.editable.of(editable),
				editable ? [errors, history(), keymap.of(historyKeymap)] : [],
				EditorView.contentAttributes.of({
					"aria-label": "Workflow source",
					"aria-readonly": String(!editable),
					tabindex: "0",
				}),
				javascript({ typescript: true }),
				syntaxHighlighting(defaultHighlightStyle),
				lineNumbers(),
				highlightActiveLine(),
				EditorView.lineWrapping,
				EditorView.theme({ "&": { maxHeight: "60vh" }, ".cm-scroller": { overflow: "auto" } }),
				original === undefined ? [] : unifiedMergeView({ original, mergeControls: false }),
				EditorView.updateListener.of((update) => {
					if (update.docChanged) {
						changed(update.state.doc.toString());
					}
					if (update.selectionSet) {
						moved(update.state.doc.lineAt(update.state.selection.main.head).number);
					}
				}),
			],
		});
		editor.current = view;
		return () => {
			view.destroy();
			editor.current = null;
		};
	}, [source, original, editable]);
	useEffect(() => {
		const view = editor.current;
		if (!selection || !view || selection.line < 1 || selection.line > view.state.doc.lines) {
			return;
		}
		const line = view.state.doc.line(selection.line);
		view.dispatch({
			selection: { anchor: line.from, head: line.to },
			effects: EditorView.scrollIntoView(line.from, { y: "center" }),
		});
	}, [selection]);
	useEffect(() => {
		const view = editor.current;
		if (!editable || !view) {
			return;
		}
		if (!diagnostic || diagnostic.line < 1 || diagnostic.line > view.state.doc.lines) {
			view.dispatch({ effects: markError.of(Decoration.none) });
			return;
		}
		const line = view.state.doc.line(diagnostic.line);
		const error = Decoration.widget({
			block: true,
			side: 1,
			widget: new LineError(`Line ${diagnostic.line} · ${diagnostic.message}`),
		});
		view.dispatch({
			effects: [
				markError.of(Decoration.set([error.range(line.to)])),
				EditorView.scrollIntoView(line.from, { y: "center" }),
			],
		});
	}, [diagnostic, editable]);
	return (
		<div
			ref={parent}
			className="min-w-0 overflow-hidden rounded-lg border text-sm focus-within:ring-2 focus-within:ring-ring"
		/>
	);
}
