export function groupsOf<T, K>(rows: T[], key: (item: T) => K) {
	const groups = new Map<K, T[]>();
	for (const row of rows) {
		const id = key(row);
		const list = groups.get(id);
		if (list) {
			list.push(row);
		} else {
			groups.set(id, [row]);
		}
	}
	return groups;
}

export function resourcePurpose(operation: string) {
	switch (operation) {
		case "REVIEW": {
			return "Reviews";
		}
		case "TURN":
		case "FEEDBACK":
		case "MENTORING": {
			return "Mentoring";
		}
		case "CALIBRATION": {
			return "Calibration";
		}
		default: {
			return "Other";
		}
	}
}
