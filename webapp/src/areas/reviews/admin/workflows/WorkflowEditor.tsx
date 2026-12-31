import { history, historyKeymap } from "@codemirror/commands";
import { javascript } from "@codemirror/lang-javascript";
import { defaultHighlightStyle, syntaxHighlighting } from "@codemirror/language";
import { unifiedMergeView } from "@codemirror/merge";
import { EditorState } from "@codemirror/state";
import { EditorView, keymap, highlightActiveLine, lineNumbers } from "@codemirror/view";
import { useEffect, useEffectEvent, useRef } from "react";

export interface WorkflowEditorProps {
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
				editable ? [history(), keymap.of(historyKeymap)] : [],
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
	return (
		<div
			ref={parent}
			className="min-w-0 overflow-hidden rounded-lg border text-sm focus-within:ring-2 focus-within:ring-ring"
		/>
	);
}
