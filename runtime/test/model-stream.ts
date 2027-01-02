export interface Call {
	name: string;
	arguments: object;
	// What the model writes beside the call.
	words?: string;
}
// The model writes words and calls no tool.
export interface Words {
	words: string;
}
export function modelStream(raw: string, call: Call | Words) {
	const chunk = {
		id: "one",
		created: 1,
		model: "test",
		object: "chat.completion.chunk",
		choices: [
			{
				index: 0,
				delta: {
					role: "assistant",
					...(call.words === undefined ? {} : { content: call.words }),
					...("name" in call
						? {
								tool_calls: [
									{
										index: 0,
										id: `call-${crypto.randomUUID()}`,
										type: "function",
										function: { name: call.name, arguments: JSON.stringify(call.arguments) },
									},
								],
							}
						: {}),
				},
				finish_reason: "name" in call ? "tool_calls" : "stop",
			},
		],
		usage: { prompt_tokens: Math.ceil(raw.length / 4), completion_tokens: 10 },
	};
	return `data: ${JSON.stringify(chunk)}\n\ndata: [DONE]\n\n`;
}
