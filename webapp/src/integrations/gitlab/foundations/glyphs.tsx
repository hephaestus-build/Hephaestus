// GitLab Inc. · @gitlab/svgs 3.170.0 · See foundations/NOTICE.txt.
import type { ComponentProps } from "react";
import type { Glyph } from "@/domain/integrations/contract/define-integration";

type Props = ComponentProps<Glyph>;
export function EyeSlash({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M14.776 2.284a.75.75 0 00-1.06-1.06l-1.953 1.953C10.707 2.499 9.44 2 8 2 5.506 2 3.533 3.49 2.24 4.86A14.615 14.615 0 00.226 7.576a5.39 5.39 0 00-.028.052l-.008.014-.003.005v.002L.85 8l-.663-.35L.002 8l.185.35L.85 8l-.663.35v.002l.002.002.004.007.012.023c.01.02.026.047.046.082a14.417 14.417 0 00.82 1.262c.47.647 1.13 1.447 1.96 2.18L1.22 13.72a.75.75 0 101.06 1.06L14.776 2.284zm-10.681 8.56l1.32-1.32a3 3 0 014.109-4.109l1.148-1.147C9.864 3.8 8.969 3.5 8 3.5c-1.88 0-3.483 1.134-4.67 2.39A13.114 13.114 0 001.716 8c.13.213.32.508.567.846a11.98 11.98 0 001.811 1.998zm9.42-5.166a.75.75 0 011.053.122c.447.564.901 1.2 1.245 1.85l.185.35-.185.35L15.15 8l.663.351-.001.002-.003.005-.008.014a9.81 9.81 0 01-.53.865 14.62 14.62 0 01-1.51 1.903C12.467 12.51 10.494 14 8 14a6.939 6.939 0 01-1.021-.08l-.02-.002-.006-.001h-.002l.12-.741-.12.74a.75.75 0 01.239-1.48h.002l.011.001a6.024 6.024 0 00.235.03c.158.017.362.033.562.033 1.88 0 3.483-1.134 4.67-2.39a13.11 13.11 0 001.616-2.115 12.33 12.33 0 00-.893-1.263.75.75 0 01.121-1.054z"
			/>
		</svg>
	);
}
export function Warning({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M8.429 2.746a.5.5 0 00-.858 0L1.58 12.743a.5.5 0 00.429.757h11.984a.5.5 0 00.43-.757L8.428 2.746zm-2.144-.77C7.06.68 8.939.68 9.715 1.975l5.993 9.996c.799 1.333-.161 3.028-1.716 3.028H2.008C.453 15-.507 13.305.292 11.972l5.993-9.997zM9 11.5a1 1 0 11-2 0 1 1 0 012 0zm-.25-5.75a.75.75 0 00-1.5 0v3a.75.75 0 001.5 0v-3z"
			/>
		</svg>
	);
}

export function Approval({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4 6.5a1.5 1.5 0 100-3 1.5 1.5 0 000 3zM7 5a2.99 2.99 0 01-.87 2.113A3.997 3.997 0 018 10.5V12a2 2 0 01-2 2H2a2 2 0 01-2-2v-1.5c0-1.427.747-2.679 1.87-3.387A3 3 0 117 5zm-5.5 5.5a2.5 2.5 0 015 0V12a.5.5 0 01-.5.5H2a.5.5 0 01-.5-.5v-1.5zm14.28-5.22a.75.75 0 00-1.06-1.06L12 6.94l-1.22-1.22a.75.75 0 10-1.06 1.06l1.75 1.75a.75.75 0 001.06 0l3.25-3.25z"
			/>
		</svg>
	);
}
export function ApprovalSolid({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4 6.5a1.5 1.5 0 100-3 1.5 1.5 0 000 3zM7 5a2.99 2.99 0 01-.87 2.113A3.997 3.997 0 018 10.5V12a2 2 0 01-2 2H2a2 2 0 01-2-2v-1.5c0-1.427.747-2.679 1.87-3.387A3 3 0 117 5zm8.78.28a.75.75 0 00-1.06-1.06L12 6.94l-1.22-1.22a.75.75 0 10-1.06 1.06l1.75 1.75a.75.75 0 001.06 0l3.25-3.25z"
			/>
		</svg>
	);
}
export function Unapproval({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4 6.5a1.5 1.5 0 100-3 1.5 1.5 0 000 3zM7 5a2.99 2.99 0 01-.87 2.113A3.997 3.997 0 018 10.5V12a2 2 0 01-2 2H2a2 2 0 01-2-2v-1.5c0-1.427.747-2.679 1.87-3.387A3 3 0 117 5zm-5.5 5.5a2.5 2.5 0 015 0V12a.5.5 0 01-.5.5H2a.5.5 0 01-.5-.5v-1.5zm9.72-6.28a.75.75 0 011.06 0l1.22 1.22 1.22-1.22a.75.75 0 111.06 1.06L14.56 6.5l1.22 1.22a.75.75 0 01-1.06 1.06L13.5 7.56l-1.22 1.22a.75.75 0 11-1.06-1.06l1.22-1.22-1.22-1.22a.75.75 0 010-1.06z"
			/>
		</svg>
	);
}
export function Assignee({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4 6.5a1.5 1.5 0 100-3 1.5 1.5 0 000 3zM7 5a2.99 2.99 0 01-.87 2.113A3.997 3.997 0 018 10.5V12a2 2 0 01-2 2H2a2 2 0 01-2-2v-1.5c0-1.427.747-2.679 1.87-3.387A3 3 0 117 5zm-5.5 5.5a2.5 2.5 0 015 0V12a.5.5 0 01-.5.5H2a.5.5 0 01-.5-.5v-1.5zM13 10a.75.75 0 01-.75-.75v-1.5h-1.5a.75.75 0 010-1.5h1.5v-1.5a.75.75 0 011.5 0v1.5h1.5a.75.75 0 010 1.5h-1.5v1.5A.75.75 0 0113 10z"
			/>
		</svg>
	);
}
export function Branch({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M11.5 4.5a1 1 0 100-2 1 1 0 000 2zm2.5-1a2.501 2.501 0 01-1.872 2.42A3.502 3.502 0 018.75 8.5h-1.5a2 2 0 00-1.965 1.626 2.501 2.501 0 11-1.535-.011v-4.23a2.501 2.501 0 111.5 0v1.742a3.484 3.484 0 012-.627h1.5a2 2 0 001.823-1.177A2.5 2.5 0 1114 3.5zm-8.5 9a1 1 0 11-2 0 1 1 0 012 0zm0-9a1 1 0 11-2 0 1 1 0 012 0z"
			/>
		</svg>
	);
}
export function BranchDeleted({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M10.28 1.22a.75.75 0 10-1.06 1.06l1.22 1.22-1.22 1.22a.75.75 0 001.06 1.06l1.22-1.22 1.22 1.22a.75.75 0 101.06-1.06L12.56 3.5l1.22-1.22a.75.75 0 00-1.06-1.06L11.5 2.44l-1.22-1.22zm-2.5 6a.75.75 0 010 1.06l-2.045 2.046A2.499 2.499 0 014.5 15a2.5 2.5 0 01-.75-4.886V5.886a2.501 2.501 0 111.5 0v2.803l1.47-1.47a.75.75 0 011.06 0zM5.5 12.5a1 1 0 11-2 0 1 1 0 012 0zm0-9a1 1 0 11-2 0 1 1 0 012 0z"
			/>
		</svg>
	);
}
export function Calendar({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4.75 1a.75.75 0 01.75.75V3h5V1.75a.75.75 0 011.5 0V3h2a1 1 0 011 1v10a1 1 0 01-1 1H2a1 1 0 01-1-1V4a1 1 0 011-1h2V1.75A.75.75 0 014.75 1zM2.5 4.5V6h11V4.5h-11zm0 9v-6h11v6h-11zM11 11a1 1 0 100-2 1 1 0 000 2z"
			/>
		</svg>
	);
}
export function CalendarOverdue({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M5 1a.75.75 0 01.75.75V3h5V1.75a.75.75 0 011.5 0V3H14a1 1 0 011 1v4.25a.75.75 0 01-1.5 0V7.5h-11v6h5.75a.75.75 0 010 1.5H2a1 1 0 01-1-1V4a1 1 0 011-1h2.25V1.75A.75.75 0 015 1zM2.5 6h11V4.5h-11V6zm8.78 4.22a.75.75 0 10-1.06 1.06L11.94 13l-1.72 1.72a.75.75 0 101.06 1.06L13 14.06l1.72 1.72a.75.75 0 101.06-1.06L14.06 13l1.72-1.72a.75.75 0 10-1.06-1.06L13 11.94l-1.72-1.72z"
			/>
		</svg>
	);
}
export function Commit({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M8 10.5a2.5 2.5 0 100-5 2.5 2.5 0 000 5zM8 12c1.953 0 3.579-1.4 3.93-3.25h3.32a.75.75 0 000-1.5h-3.32a4.001 4.001 0 00-7.86 0H.75a.75.75 0 000 1.5h3.32A4.001 4.001 0 008 12z"
			/>
		</svg>
	);
}
export function CommentDots({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3 1a3 3 0 00-3 3v11.25a.75.75 0 001.28.53L4.063 13H13a3 3 0 003-3V4a3 3 0 00-3-3H3zM1.5 4A1.5 1.5 0 013 2.5h10A1.5 1.5 0 0114.5 4v6a1.5 1.5 0 01-1.5 1.5H3.443l-.22.22L1.5 13.44V4zM11 8a1 1 0 100-2 1 1 0 000 2zM9 7a1 1 0 11-2 0 1 1 0 012 0zM5 8a1 1 0 100-2 1 1 0 000 2z"
			/>
		</svg>
	);
}
export function DashCircle({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6.66.112a8.049 8.049 0 012.68 0 .75.75 0 11-.25 1.479 6.549 6.549 0 00-2.18 0A.75.75 0 116.66.11zm4.924 1.54a.75.75 0 011.046-.177 8.04 8.04 0 011.895 1.895.75.75 0 11-1.223.869 6.54 6.54 0 00-1.54-1.541.75.75 0 01-.178-1.046zm-7.168 0a.75.75 0 01-.177 1.046 6.541 6.541 0 00-1.541 1.54.75.75 0 01-1.223-.868A8.042 8.042 0 013.37 1.475a.75.75 0 011.046.177zM.976 6.045a.75.75 0 01.615.865 6.549 6.549 0 000 2.18.75.75 0 11-1.48.25 8.048 8.048 0 010-2.68.75.75 0 01.865-.615zm14.048 0a.75.75 0 01.864.615 8.047 8.047 0 010 2.68.75.75 0 11-1.479-.25 6.552 6.552 0 000-2.18.75.75 0 01.615-.865zm-13.372 5.54a.75.75 0 011.046.176 6.54 6.54 0 001.54 1.541.75.75 0 11-.868 1.223 8.04 8.04 0 01-1.895-1.895.75.75 0 01.177-1.046zm12.696 0a.75.75 0 01.177 1.045 8.04 8.04 0 01-1.895 1.895.75.75 0 11-.869-1.223 6.538 6.538 0 001.541-1.54.75.75 0 011.046-.178zm-8.303 3.439a.75.75 0 01.865-.615 6.552 6.552 0 002.18 0 .75.75 0 11.25 1.48 8.047 8.047 0 01-2.68 0 .75.75 0 01-.615-.865z"
			/>
		</svg>
	);
}
export function Deployments({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3.75 1a.75.75 0 000 1.5h6.5a3.25 3.25 0 013.25 3.25V9.5h-.75a.75.75 0 000 1.5H15V5.75A4.75 4.75 0 0010.25 1h-6.5zM13 14.25a.75.75 0 01-.75.75h-6.5A4.75 4.75 0 011 10.25V5h2.25a.75.75 0 010 1.5H2.5v3.75a3.25 3.25 0 003.25 3.25h6.5a.75.75 0 01.75.75zM6.22 5.22a.75.75 0 011.06 0l2.25 2.25.53.53-.53.53-2.25 2.25a.75.75 0 11-1.06-1.06L7.94 8 6.22 6.28a.75.75 0 010-1.06z"
			/>
		</svg>
	);
}
export function DocCode({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M12.5 14.5V6H9.75A1.75 1.75 0 018 4.25V1.5H3.5v13h9zm-.121-10L9.5 1.621V4.25c0 .138.112.25.25.25h2.629zM2 1a1 1 0 011-1h6.586a1 1 0 01.707.293l3.414 3.414a1 1 0 01.293.707V15a1 1 0 01-1 1H3a1 1 0 01-1-1V1zm5.75 10.5a.75.75 0 000 1.5h2.5a.75.75 0 000-1.5h-2.5zM6.28 6.22a.75.75 0 00-1.06 1.06L6.44 8.5 5.22 9.72a.75.75 0 101.06 1.06l1.75-1.75.53-.53-.53-.53-1.75-1.75z"
			/>
		</svg>
	);
}
export function DottedCircle({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 27 27"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				d="M13.5 26.5c1.412 0 2.794-.225 4.107-.662l-.316-.949a11.994 11.994 0 01-3.792.611v1m6.06-1.495a13.047 13.047 0 003.321-2.504l-.721-.692a12.053 12.053 0 01-3.067 2.312l.467.884m4.66-4.147a12.947 12.947 0 001.777-3.762l-.961-.276a11.94 11.94 0 01-1.64 3.471l.824.567m2.184-5.761a13.188 13.188 0 00-.158-4.171l-.98.197a12.117 12.117 0 01.146 3.853l.993.122m-.738-6.189a12.967 12.967 0 00-2.075-3.605l-.776.631c.812.999 1.46 2.122 1.916 3.327l.935-.353m-3.539-5.133a12.99 12.99 0 00-3.512-2.229l-.394.919a12 12 0 013.242 2.058l.664-.748M16.664.89a13.055 13.055 0 00-4.178-.349l.077.997a12 12 0 013.859.322l.243-.97M10.427.868a12.92 12.92 0 00-3.832 1.619l.532.847a11.95 11.95 0 013.536-1.494l-.236-.972M4.91 3.746a13.086 13.086 0 00-2.643 3.212l.864.504a12.051 12.051 0 012.441-2.966l-.661-.75m-3.54 5.076a12.953 12.953 0 00-.854 4.072l.999.046c.06-1.3.328-2.564.788-3.758l-.933-.36m-.78 6.202a12.9 12.9 0 001.14 4l.905-.425a11.916 11.916 0 01-1.052-3.692l-.993.116m2.177 5.814a12.966 12.966 0 002.866 3.01l.606-.796a12.058 12.058 0 01-2.646-2.783l-.825.565m4.665 4.164c1.23.65 2.559 1.1 3.943 1.328l.162-.987a11.907 11.907 0 01-3.638-1.225l-.468.884m6.02 1.501h.048v-1h-.044l-.004 1"
			/>
		</svg>
	);
}
export function EntityBlocked({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M12 2.5H4A1.5 1.5 0 002.5 4v8A1.5 1.5 0 004 13.5h8a1.5 1.5 0 001.5-1.5V4A1.5 1.5 0 0012 2.5zM4 1a3 3 0 00-3 3v8a3 3 0 003 3h8a3 3 0 003-3V4a3 3 0 00-3-3H4zm6.217 8.156a2.5 2.5 0 00-3.373-3.373l3.373 3.373zm-1.06 1.061a2.5 2.5 0 01-3.373-3.373l3.372 3.373zM8 12a4 4 0 100-8 4 4 0 000 8z"
			/>
		</svg>
	);
}
export function Environment({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6.712 5.997l3.291-3.29 3.29 3.29-3.29 3.29-3.29-3.29zm2.584-4.705a1 1 0 011.414 0l3.998 3.998a1 1 0 010 1.414l-3.998 3.998a1 1 0 01-1.414 0L7.827 9.233l-1.242 1.243a3 3 0 11-1.06-1.06l1.242-1.243-1.469-1.469a1 1 0 010-1.414l3.998-3.998zM4 13.5a1.5 1.5 0 100-3 1.5 1.5 0 000 3z"
			/>
		</svg>
	);
}
export function Epic({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M1.5 8.5l2.5-6h8l2.5 6h-13zM0 8.569v2.181c0 .966.784 1.75 1.75 1.75H2v.75c0 .966.784 1.75 1.75 1.75h8.5a.75.75 0 000-1.5h-8.5a.25.25 0 01-.25-.25v-.75h10.25a.75.75 0 000-1.5h-12a.25.25 0 01-.25-.25V10h13a1.5 1.5 0 001.385-2.077l-2.629-6.308A1 1 0 0012.333 1H3.667a1 1 0 00-.923.615L.115 7.923A1.498 1.498 0 000 8.569z"
			/>
		</svg>
	);
}
export function EpicClosed({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4 2.5l-2.5 6h13l-2.5-6H4zm-4 8.25V8.569c-.01-.212.026-.431.115-.646l2.629-6.308A1 1 0 013.667 1h8.666a1 1 0 01.923.615l2.629 6.308A1.5 1.5 0 0114.5 10h-13v.75c0 .138.112.25.25.25h12a.75.75 0 010 1.5H3.5v.75c0 .138.112.25.25.25h8.5a.75.75 0 010 1.5h-8.5A1.75 1.75 0 012 13.25v-.75h-.25A1.75 1.75 0 010 10.75zm10.28-5.72a.75.75 0 10-1.06-1.06L7.5 5.69l-.72-.72a.75.75 0 10-1.06 1.06l1.25 1.25a.75.75 0 001.06 0l2.25-2.25z"
			/>
		</svg>
	);
}
export function FileModified({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4 3.5h8a.5.5 0 01.5.5v8a.5.5 0 01-.5.5H4a.5.5 0 01-.5-.5V4a.5.5 0 01.5-.5zM2 4a2 2 0 012-2h8a2 2 0 012 2v8a2 2 0 01-2 2H4a2 2 0 01-2-2V4zm6 6a2 2 0 100-4 2 2 0 000 4z"
			/>
		</svg>
	);
}
export function IssueTypeIssue({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3 2.5h6a.5.5 0 01.5.5v10a.5.5 0 01-.5.5H3a.5.5 0 01-.5-.5V3a.5.5 0 01.5-.5zM1 3a2 2 0 012-2h6a2 2 0 011.97 1.658l2.913 1.516a1.75 1.75 0 01.744 2.36l-3.878 7.45a.753.753 0 01-.098.145c-.36.526-.965.871-1.651.871H3a2 2 0 01-2-2V3zm10 7.254l2.297-4.413a.25.25 0 00-.106-.337L11 4.364v5.89z"
			/>
		</svg>
	);
}
export function IssueTypeTask({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M13.78 3.43a.75.75 0 00-1.06-1.06L7.162 7.927 5.289 5.991a.75.75 0 10-1.078 1.043l2.403 2.484a.75.75 0 001.07.01L13.78 3.43zM2.5 9.75a.75.75 0 00-1.5 0V12a3 3 0 003 3h8a3 3 0 003-3V9.75a.75.75 0 00-1.5 0V12a1.5 1.5 0 01-1.5 1.5H4A1.5 1.5 0 012.5 12V9.75z"
			/>
		</svg>
	);
}
export function IssueTypeIncident({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M2.5 12.25a1.5 1.5 0 001.5 1.5h8a1.5 1.5 0 001.5-1.5v-8a1.5 1.5 0 00-1.5-1.5H4a1.5 1.5 0 00-1.5 1.5v8zm1.5 3a3 3 0 01-3-3v-8a3 3 0 013-3h8a3 3 0 013 3v8a3 3 0 01-3 3H4zM9 11a1 1 0 11-2 0 1 1 0 012 0zm-.25-5.75a.75.75 0 00-1.5 0v3a.75.75 0 001.5 0v-3z"
			/>
		</svg>
	);
}
export function IssueTypeKeyresult({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M13.5 5.25a.75.75 0 001.5 0V1h-4.25a.75.75 0 000 1.5h1.69L7.94 7H4.75a.75.75 0 00-.53.22l-3 3a.75.75 0 00.53 1.28H4.5v2.75a.75.75 0 001.28.53l3-3a.75.75 0 00.22-.53V8.06l4.5-4.5v1.69zM7.47 8.53a.756.756 0 01-.029-.03h-2.38L3.56 10H6v2.44l1.5-1.5V8.558a.756.756 0 01-.03-.029z"
			/>
		</svg>
	);
}
export function IssueTypeObjective({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M13.037.057A.75.75 0 0113.5.75V2.5h1.75a.75.75 0 01.53 1.28l-3 3a.75.75 0 01-.53.22h-.377a4 4 0 11-4.797-2.892.75.75 0 01.347 1.46A2.5 2.5 0 1010.29 7h-.23L8.53 8.53a.75.75 0 11-1.06-1.06L9 5.94V3.75a.75.75 0 01.22-.53l3-3a.75.75 0 01.817-.163zM10.5 4.061V5.5h1.44l1.5-1.5H12V2.56l-1.5 1.5zM4.82 2.33a6.5 6.5 0 013.853-.796.75.75 0 10.155-1.492 8 8 0 107.129 7.128.75.75 0 10-1.492.155A6.5 6.5 0 114.82 2.331z"
			/>
		</svg>
	);
}
export function IssueTypeRequirements({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3 2.5a.5.5 0 00-.5.5v10a.5.5 0 00.5.5h5.25a.75.75 0 010 1.5H3a2 2 0 01-2-2V3a2 2 0 012-2h10a2 2 0 012 2v6.25a.75.75 0 01-1.5 0V3a.5.5 0 00-.5-.5H3zm12.28 8.72a.75.75 0 010 1.06l-2.5 2.5a.75.75 0 01-1.06 0l-1-1a.75.75 0 111.06-1.06l.47.47 1.97-1.97a.75.75 0 011.06 0zM4.75 4a.75.75 0 000 1.5h6.5a.75.75 0 000-1.5h-6.5zM4 8a.75.75 0 01.75-.75h6.5a.75.75 0 010 1.5h-6.5A.75.75 0 014 8zm.75 2.5a.75.75 0 000 1.5h3.5a.75.75 0 000-1.5h-3.5z"
			/>
		</svg>
	);
}
export function IssueTypeTestCase({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3.75 0a.75.75 0 000 1.5H4V12a4 4 0 008 0V1.5h.25a.75.75 0 000-1.5h-8.5zm6.75 1.5h-5V4h5V1.5zm0 8.5H8.75a.75.75 0 000 1.5h1.75v.5a2.5 2.5 0 01-5 0V5.5h5V7H8.75a.75.75 0 000 1.5h1.75V10z"
			/>
		</svg>
	);
}
export function IssueTypeTicket({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M.879 10.879l.182.182.878.878a1.5 1.5 0 012.121 2.122l.88.878.181.182L6 16l1.06-1.06 7.88-7.88L16 6l-.879-.879-.182-.182-.878-.878a1.5 1.5 0 01-2.122-2.121l-.878-.88-.182-.181L10 0 8.94 1.06 1.06 8.94 0 10l.879.879zM3 10c-.268 0-.529.036-.777.102L2.121 10l4.41-4.409 3.878 3.879L6 13.879l-.102-.102A3 3 0 003 10zm8.47-1.591L13.879 6l-.102-.102a3 3 0 01-3.675-3.675L10 2.121l-2.409 2.41 3.879 3.878z"
			/>
		</svg>
	);
}
export function Iteration({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3.391 4.844a3.375 3.375 0 111.485 6.406h-.002a3.865 3.865 0 01-.06 0H.75a.75.75 0 000 1.5h12.379l-.97.97a.75.75 0 101.061 1.06l2.25-2.25L16 12l-.53-.53-2.25-2.25a.75.75 0 10-1.06 1.06l.97.97H8.392A4.874 4.874 0 10.018 8.298a.75.75 0 101.495-.13A3.375 3.375 0 013.39 4.844z"
			/>
		</svg>
	);
}
export function Label({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M9.664 1a1.75 1.75 0 00-1.237.512L1.514 8.419a1.75 1.75 0 00-.001 2.475L5.1 14.48a1.75 1.75 0 002.474 0l6.914-6.906A1.75 1.75 0 0015 6.335V1H9.664zm-.177 1.573a.25.25 0 01.177-.073H13.5v3.835a.25.25 0 01-.073.177L6.513 13.42a.25.25 0 01-.353 0L2.574 9.833a.25.25 0 010-.353l6.913-6.907zM11 6a1 1 0 100-2 1 1 0 000 2z"
			/>
		</svg>
	);
}
export function Lock({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4 5a4 4 0 118 0v1h1a1 1 0 011 1v7a1 1 0 01-1 1H3a1 1 0 01-1-1V7a1 1 0 011-1h1V5zm6.5 0v1h-5V5a2.5 2.5 0 015 0zm-7 2.5v6h9v-6h-9zM9 12V9H7v3h2z"
			/>
		</svg>
	);
}
export function LockOpen({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M7.523.029a4 4 0 014.37 3.05.75.75 0 01-1.46.345 2.5 2.5 0 00-4.933.592V7H13a1 1 0 011 1v7a1 1 0 01-1 1H3a1 1 0 01-1-1V8a1 1 0 011-1h1.75H4V4.024A4 4 0 017.523.029zM3.5 8.5v6h9v-6h-9zM9 10H7v3h2v-3z"
			/>
		</svg>
	);
}
export function Milestone({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				d="M8.354 2.664a.5.5 0 00-.708 0L2.664 7.646a.5.5 0 000 .708l4.982 4.982a.5.5 0 00.708 0l4.982-4.982a.5.5 0 000-.708L8.354 2.664zm-1.768-1.06a2 2 0 012.828 0l4.982 4.982a2 2 0 010 2.828l-4.982 4.982a2 2 0 01-2.828 0L1.604 9.414a2 2 0 010-2.828l4.982-4.982z"
				clipRule="evenodd"
			/>
		</svg>
	);
}
export function Pencil({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M2.5 13.5v-1.879l7.28-7.28 1.88 1.879-7.28 7.28H2.5zm10.22-8.341l.805-.805a.5.5 0 000-.708l-1.171-1.171a.5.5 0 00-.708 0l-.805.805 1.879 1.88zM1 13.5V11l9.586-9.586a2 2 0 012.828 0l1.172 1.172a2 2 0 010 2.828L5 15H1v-1.5z"
			/>
		</svg>
	);
}
export function Pipeline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6.272 3.864a4.5 4.5 0 10-.1 8.314.75.75 0 10-.557-1.393 3 3 0 11.066-5.543.75.75 0 10.59-1.378zM11.5 11a3 3 0 100-6 3 3 0 000 6zm0 1.5a4.5 4.5 0 100-9 4.5 4.5 0 000 9zM6 8a1.5 1.5 0 11-3 0 1.5 1.5 0 013 0z"
			/>
		</svg>
	);
}
export function Project({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M9.5 14.5l-6-2.5V4l6-2.5v13zm-6.885-1.244A1 1 0 012 12.333V3.667a1 1 0 01.615-.923L8.923.115A1.5 1.5 0 0111 1.5V2h1.25c.966 0 1.75.783 1.75 1.75v8.5A1.75 1.75 0 0112.25 14H11v.5a1.5 1.5 0 01-2.077 1.385l-6.308-2.629zM11 12.5h1.25a.25.25 0 00.25-.25v-8.5a.25.25 0 00-.25-.25H11v9z"
			/>
		</svg>
	);
}
export function QuestionO({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M14.5 8a6.5 6.5 0 11-13 0 6.5 6.5 0 0113 0zM16 8A8 8 0 110 8a8 8 0 0116 0zM4.927 4.99c-.285.429-.427.853-.427 1.27 0 .203.09.392.27.566.18.174.4.26.661.26.443 0 .744-.248.903-.746.168-.475.373-.835.616-1.08.243-.244.62-.366 1.134-.366.439 0 .797.12 1.075.363.277.242.416.54.416.892a.97.97 0 01-.136.502 1.91 1.91 0 01-.336.419 14.35 14.35 0 01-.648.558c-.34.282-.611.525-.812.73-.2.205-.362.443-.483.713-.322 1.245 1.35 1.345 1.736.456.047-.086.118-.18.213-.284.096-.103.223-.223.382-.36a41.14 41.14 0 001.194-1.034c.221-.204.412-.448.573-.73a1.95 1.95 0 00.242-.984c0-.475-.141-.915-.424-1.32-.282-.406-.682-.726-1.2-.962-.518-.235-1.115-.353-1.792-.353-.728 0-1.365.14-1.911.423-.546.282-.961.637-1.246 1.066zm2.14 7.08a1 1 0 102 0 1 1 0 00-2 0z"
			/>
		</svg>
	);
}
export function QuickActions({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3 2.5h10a.5.5 0 01.5.5v10a.5.5 0 01-.5.5H3a.5.5 0 01-.5-.5V3a.5.5 0 01.5-.5zM1 3a2 2 0 012-2h10a2 2 0 012 2v10a2 2 0 01-2 2H3a2 2 0 01-2-2V3zm8.717 1.97a.75.75 0 10-1.434-.44l-2 6.5a.75.75 0 001.434.44l2-6.5z"
			/>
		</svg>
	);
}
export function Retry({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M7.32.029a8 8 0 017.18 3.307V1.75a.75.75 0 011.5 0V6h-4.25a.75.75 0 010-1.5h1.727A6.5 6.5 0 001.694 6.424.75.75 0 11.239 6.06 8 8 0 017.319.03zm-3.4 14.852A8 8 0 0015.76 9.94a.75.75 0 00-1.455-.364A6.5 6.5 0 012.523 11.5H4.25a.75.75 0 000-1.5H0v4.25a.75.75 0 001.5 0v-1.586a8 8 0 002.42 2.217z"
			/>
		</svg>
	);
}
export function RocketLaunch({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M15.808 0a9.999 9.999 0 00-7.142 3H6.75A2.75 2.75 0 004 5.75V8h2l2 2v2h2.25A2.75 2.75 0 0013 9.25V7.334a9.998 9.998 0 003-7.142V0h-.192zM6.44 6.5a9.964 9.964 0 011.015-2H6.75c-.69 0-1.25.56-1.25 1.25v.75h.94zm3.06 4v-.94a9.966 9.966 0 002-1.015v.705c0 .69-.56 1.25-1.25 1.25H9.5zm4.88-8.88a8.502 8.502 0 00-6.71 5.928l.782.783a8.502 8.502 0 005.928-6.71zm-11.6 8.66a.75.75 0 10-1.06-1.06l-1.5 1.5a.75.75 0 101.06 1.06l1.5-1.5zm3 1a.75.75 0 10-1.06-1.06l-4.5 4.5a.75.75 0 101.06 1.06l4.5-4.5zm1 1.94a.75.75 0 010 1.06l-1.5 1.5a.75.75 0 01-1.06-1.06l1.5-1.5a.75.75 0 011.06 0z"
			/>
		</svg>
	);
}
export function Snippet({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3.625.1A.75.75 0 014.65.375L8 6.177 11.35.375a.75.75 0 111.3.75L8.864 7.677l1.97 3.412A2.503 2.503 0 0114 13.5a2.5 2.5 0 11-4.425-1.595L7.999 9.176l-.26.45a.75.75 0 01-1.298-.751l.692-1.199L3.35 1.125A.75.75 0 013.625.1zM5.5 13.5a1 1 0 11-2 0 1 1 0 012 0zm1.5 0a2.5 2.5 0 11-5 0 2.5 2.5 0 015 0zm5.5 0a1 1 0 11-2 0 1 1 0 012 0z"
			/>
		</svg>
	);
}
export function StatusAlert({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 12 12"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M12 6A6 6 0 110 6a6 6 0 0112 0zM5 3a1 1 0 012 0v3a1 1 0 01-2 0V3zm1 5a1 1 0 100 2 1 1 0 000-2z"
			/>
		</svg>
	);
}
export function StatusCancelled({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 12 12"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6 12A6 6 0 106 0a6 6 0 000 12zM4.28 3.22a.75.75 0 00-1.06 1.06l4.5 4.5a.75.75 0 001.06-1.06l-4.5-4.5z"
			/>
		</svg>
	);
}
export function StatusFailed({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 12 12"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6 12A6 6 0 106 0a6 6 0 000 12zM3 5a1 1 0 000 2h6a1 1 0 100-2H3z"
			/>
		</svg>
	);
}
export function StatusHealth({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M7.999 1a.75.75 0 01.715.521L12 11.79l1.286-4.018A.75.75 0 0114 7.25h1.25a.75.75 0 010 1.5h-.703l-1.833 5.729a.75.75 0 01-1.428 0L8.005 4.226l-2.29 7.25a.75.75 0 01-1.42.03L3.031 8.03l-.07.208a.75.75 0 01-.711.513H.75a.75.75 0 010-1.5h.96l.578-1.737a.75.75 0 011.417-.02L4.95 8.919l2.335-7.394A.75.75 0 017.999 1z"
			/>
		</svg>
	);
}
export function StatusPaused({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 12 12"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M12 6A6 6 0 110 6a6 6 0 0112 0zM3 3.5a.5.5 0 01.5-.5h1a.5.5 0 01.5.5v5a.5.5 0 01-.5.5h-1a.5.5 0 01-.5-.5v-5zM7.5 3a.5.5 0 00-.5.5v5a.5.5 0 00.5.5h1a.5.5 0 00.5-.5v-5a.5.5 0 00-.5-.5h-1z"
			/>
		</svg>
	);
}
export function StatusRunning({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 12 12"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6 12A6 6 0 106 0a6 6 0 000 12zm-.629-8.42a2.5 2.5 0 011.45.059.75.75 0 00.493-1.417 4 4 0 102.464 5.092.75.75 0 10-1.417-.493 2.5 2.5 0 11-2.99-3.24z"
			/>
		</svg>
	);
}
export function StatusScheduled({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 12 12"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6 12A6 6 0 106 0a6 6 0 000 12zm.75-9a.75.75 0 00-1.5 0v3.75H8a.75.75 0 000-1.5H6.75V3z"
			/>
		</svg>
	);
}
export function StatusStopped({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 12 12"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6 12A6 6 0 106 0a6 6 0 000 12zM3.5 3a.5.5 0 00-.5.5v5a.5.5 0 00.5.5h5a.5.5 0 00.5-.5v-5a.5.5 0 00-.5-.5h-5z"
			/>
		</svg>
	);
}
export function StatusSuccess({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 12 12"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6 12A6 6 0 106 0a6 6 0 000 12zm2.576-7.02a.75.75 0 00-1.152-.96L5.45 6.389l-.92-.92A.75.75 0 003.47 6.53l1.5 1.5a.75.75 0 001.106-.05l2.5-3z"
			/>
		</svg>
	);
}
export function StatusWaiting({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 12 12"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6 10a4 4 0 100-8 4 4 0 000 8zm0 2A6 6 0 106 0a6 6 0 000 12z"
			/>
		</svg>
	);
}
export function StatusCreatedOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<circle cx="7" cy="7" r="3.25" />
		</svg>
	);
}
export function StatusManualOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<path d="M10.5 7.63V6.37l-.787-.13c-.044-.175-.132-.349-.263-.61l.481-.652-.918-.913-.657.478a2.346 2.346 0 00-.612-.26L7.656 3.5H6.388l-.132.783c-.219.043-.394.13-.612.26l-.657-.478-.918.913.437.652c-.131.218-.175.392-.262.61l-.744.086v1.261l.787.13c.044.218.132.392.263.61l-.438.651.92.913.655-.434c.175.086.394.173.613.26l.131.783h1.313l.131-.783c.219-.043.394-.13.613-.26l.656.478.918-.913-.48-.652c.13-.218.218-.435.262-.61l.656-.13zM7 8.283a1.285 1.285 0 01-1.313-1.305c0-.739.57-1.304 1.313-1.304.744 0 1.313.565 1.313 1.304 0 .74-.57 1.305-1.313 1.305z" />
		</svg>
	);
}
export function StatusPreparingOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<circle cx="7" cy="7" r="1" />
			<circle cx="10" cy="7" r="1" />
			<circle cx="4" cy="7" r="1" />
		</svg>
	);
}
export function StatusSkippedOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<path d="M6.415 7.04L4.579 5.203a.295.295 0 01.004-.416l.349-.349a.29.29 0 01.416-.004l2.214 2.214a.289.289 0 01.019.021l.132.133c.11.11.108.291 0 .398L5.341 9.573a.282.282 0 01-.398 0l-.331-.331a.285.285 0 010-.399L6.415 7.04zm2.54 0L7.119 5.203a.295.295 0 01.004-.416l.349-.349a.29.29 0 01.416-.004l2.214 2.214a.289.289 0 01.019.021l.132.133c.11.11.108.291 0 .398L7.881 9.573a.282.282 0 01-.398 0l-.331-.331a.285.285 0 010-.399L8.955 7.04z" />
		</svg>
	);
}
export function StatusPendingOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<path d="M4.7 5.3c0-.2.1-.3.3-.3h.9c.2 0 .3.1.3.3v3.4c0 .2-.1.3-.3.3H5c-.2 0-.3-.1-.3-.3V5.3m3 0c0-.2.1-.3.3-.3h.9c.2 0 .3.1.3.3v3.4c0 .2-.1.3-.3.3H8c-.2 0-.3-.1-.3-.3V5.3" />
		</svg>
	);
}
export function StatusRunningOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<path d="M7 3c2.2 0 4 1.8 4 4s-1.8 4-4 4c-1.3 0-2.5-.7-3.3-1.7L7 7V3" />
		</svg>
	);
}
export function StatusWarningOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<path d="M6 3.5c0-.3.2-.5.5-.5h1c.3 0 .5.2.5.5v4c0 .3-.2.5-.5.5h-1c-.3 0-.5-.2-.5-.5v-4m0 6c0-.3.2-.5.5-.5h1c.3 0 .5.2.5.5v1c0 .3-.2.5-.5.5h-1c-.3 0-.5-.2-.5-.5v-1" />
		</svg>
	);
}
export function StatusCanceledOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<path d="M5.2 3.8l4.9 4.9c.2.2.2.5 0 .7l-.7.7c-.2.2-.5.2-.7 0L3.8 5.2c-.2-.2-.2-.5 0-.7l.7-.7c.2-.2.5-.2.7 0" />
		</svg>
	);
}
export function StatusSuccessOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<path d="M6.278 7.697L5.045 6.464a.296.296 0 00-.42-.002l-.613.614a.298.298 0 00.002.42l1.91 1.909a.5.5 0 00.703.005l.265-.265L9.997 6.04a.291.291 0 00-.009-.408l-.614-.614a.29.29 0 00-.408-.009L6.278 7.697z" />
		</svg>
	);
}
export function StatusScheduledOutline({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 14 14"
			fill="currentColor"
		>
			<path d="M7 0a7 7 0 110 14A7 7 0 017 0zm0 1a6 6 0 100 12A6 6 0 007 1z" />
			<path d="M6.995 10.64a3.645 3.645 0 110-7.29 3.645 3.645 0 010 7.29zm0-1.042a2.603 2.603 0 100-5.206 2.603 2.603 0 000 5.206z" />
			<path d="M7.033 4.92h-.065a.488.488 0 00-.488.488v1.627c0 .27.218.488.488.488h.065c.27 0 .488-.218.488-.488V5.408a.488.488 0 00-.488-.488z" />
			<path d="M8.075 6.48H6.968a.488.488 0 00-.488.488v.065c0 .27.218.488.488.488h1.107c.27 0 .488-.218.488-.488v-.065a.488.488 0 00-.488-.488z" />
		</svg>
	);
}
export function Tag({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M11.172 5.5a.5.5 0 01.353.146l1.06-1.06-1.06 1.06L13.88 8l-2.354 2.354a.5.5 0 01-.353.146H2a.5.5 0 01-.5-.5V6a.5.5 0 01.5-.5h9.172zm3.767 1.44l-2.353-2.354A2 2 0 0011.172 4H2a2 2 0 00-2 2v4a2 2 0 002 2h9.172a2 2 0 001.414-.586l2.353-2.353L16 8l-1.06-1.06zm-8.189.31a.75.75 0 000 1.5h3.5a.75.75 0 000-1.5h-3.5z"
			/>
		</svg>
	);
}
export function Tanuki({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M14.329 6.922l-.02-.053-1.239-3.232-.668 2.044-.337 1.035H3.936L3.598 5.68l-.667-2.043-1.24 3.237-.005.01-.004.01-.018.045a2.543 2.543 0 00.848 2.93l.005.004.01.008.01.008.009.006 3.302 2.474.004.004 1.644 1.242.5.379.501-.379 1.644-1.242.006-.004 3.325-2.489.007-.005.009-.007a2.543 2.543 0 00.844-2.939l-.003-.008zm.053 4.152l-3.337 2.497-1.643 1.242-.999.755a.675.675 0 01-.813 0l-.999-.755-1.643-1.242-3.313-2.483-.018-.014-.008-.006A4.043 4.043 0 01.267 6.395l.023-.057 1.9-4.963.013-.033.081-.212.023-.06.158-.413A.565.565 0 012.941.3a.576.576 0 01.613.415l.134.41.005.017.078.239.011.033 1.242 3.802h5.953l1.241-3.802.011-.033.078-.24.006-.016.133-.41a.575.575 0 011.088-.058l.157.409.025.064.08.211.013.033 1.903 4.963.022.058a4.043 4.043 0 01-1.343 4.671l-.01.008z"
			/>
		</svg>
	);
}
export function ThumbUp({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M10.72 2.598l-.27.902L10 5h3.989a2 2 0 011.932 2.517l-1.19 4.448a4 4 0 01-4.88 2.835L3 13H0V5h3L7.39.61c1.47-1.47 3.928-.002 3.33 1.988zM3 6.5H1.5v5H3v-5zm7.232 6.85L4.5 11.843V5.621L8.451 1.67a.466.466 0 01.296-.155.533.533 0 01.314.08c.11.065.183.154.22.238.03.07.051.173.003.334l-.72 2.402-.58 1.931h6.005a.5.5 0 01.483.63l-1.19 4.447a2.5 2.5 0 01-3.05 1.773z"
			/>
		</svg>
	);
}
export function ThumbDown({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M10.72 13.402l-.27-.902L10 11h3.989a2 2 0 001.932-2.517l-1.19-4.448A4 4 0 009.852 1.2L3 3H0v8h3l4.39 4.39c1.47 1.47 3.928.002 3.33-1.988zM3 9.5H1.5v-5H3v5zm7.232-6.85L4.5 4.157v6.222l3.951 3.951c.12.119.22.149.296.155a.533.533 0 00.314-.08.533.533 0 00.22-.238.466.466 0 00.003-.334l-.72-2.402-.58-1.931h6.005a.5.5 0 00.483-.63l-1.19-4.447a2.5 2.5 0 00-3.05-1.772z"
			/>
		</svg>
	);
}
export function TodoAdd({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path d="M6.25 1a.75.75 0 010 1.5H3a.5.5 0 00-.5.5v10a.5.5 0 00.5.5h10a.5.5 0 00.5-.5V9.75a.75.75 0 011.5 0V13a2 2 0 01-2 2H3a2 2 0 01-2-2V3a2 2 0 012-2h3.25zM12 0a.75.75 0 01.75.75v2.5h2.5a.75.75 0 010 1.5h-2.5v2.5a.75.75 0 01-1.5 0v-2.5h-2.5a.75.75 0 010-1.5h2.5V.75A.75.75 0 0112 0z" />
		</svg>
	);
}
export function TodoDone({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3 13.5a.5.5 0 01-.5-.5V3a.5.5 0 01.5-.5h9.25a.75.75 0 000-1.5H3a2 2 0 00-2 2v10a2 2 0 002 2h10a2 2 0 002-2V9.75a.75.75 0 00-1.5 0V13a.5.5 0 01-.5.5H3zm12.78-8.82a.75.75 0 00-1.06-1.06L9.162 9.177 7.289 7.241a.75.75 0 10-1.078 1.043l2.403 2.484a.75.75 0 001.07.01L15.78 4.68z"
			/>
		</svg>
	);
}
export function User({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M10.5 5a2.5 2.5 0 11-5 0 2.5 2.5 0 015 0zm.514 2.63a4 4 0 10-6.028 0A4.002 4.002 0 002 11.5V13a2 2 0 002 2h8a2 2 0 002-2v-1.5a4.002 4.002 0 00-2.986-3.87zM8 9H6a2.5 2.5 0 00-2.5 2.5V13a.5.5 0 00.5.5h8a.5.5 0 00.5-.5v-1.5A2.5 2.5 0 0010 9H8z"
			/>
		</svg>
	);
}
export function Weight({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M9.25 3.75a1.25 1.25 0 11-2.5 0 1.25 1.25 0 012.5 0zM10.45 5a2.75 2.75 0 10-4.9 0H3.82a1 1 0 00-.98.804l-1.6 8A1 1 0 002.22 15h11.56a1 1 0 00.98-1.196l-1.6-8A1 1 0 0012.18 5h-1.73zM8 6.5H4.23l-1.4 7h10.34l-1.4-7H8z"
			/>
		</svg>
	);
}
export function TimeOut({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M6.229.199a8 8 0 019.727 6.964.75.75 0 01-1.492.157 6.5 6.5 0 10-7.132 7.146.75.75 0 11-.154 1.492 8 8 0 01-.95-15.76zM8 3a.75.75 0 01.75.75V9h-4a.75.75 0 010-1.5h2.5V3.75A.75.75 0 018 3zm2.22 7.22a.75.75 0 011.06 0L13 11.94l1.72-1.72a.75.75 0 111.06 1.06L14.06 13l1.72 1.72a.75.75 0 11-1.06 1.06L13 14.06l-1.72 1.72a.75.75 0 11-1.06-1.06L11.94 13l-1.72-1.72a.75.75 0 010-1.06z"
			/>
		</svg>
	);
}
export function CommentLines({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M0 4a3 3 0 013-3h10a3 3 0 013 3v6a3 3 0 01-3 3H4.063L1.28 15.78A.75.75 0 010 15.25V4zm3-1.5A1.5 1.5 0 001.5 4v9.44l1.723-1.72.22-.22H13a1.5 1.5 0 001.5-1.5V4A1.5 1.5 0 0013 2.5H3zm0 5.75a.75.75 0 01.75-.75h5.5a.75.75 0 010 1.5h-5.5A.75.75 0 013 8.25zM3.75 5a.75.75 0 000 1.5h8.5a.75.75 0 000-1.5h-8.5z"
			/>
		</svg>
	);
}
export function Information({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M14.5 8a6.5 6.5 0 11-13 0 6.5 6.5 0 0113 0zM16 8A8 8 0 110 8a8 8 0 0116 0zm-9.75 2.5a.75.75 0 000 1.5h3.5a.75.75 0 000-1.5h-1V7H7a.75.75 0 000 1.5h.25v2h-1zM8 6a1 1 0 100-2 1 1 0 000 2z"
			/>
		</svg>
	);
}
export function FileAddition({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4 3.5h8a.5.5 0 01.5.5v8a.5.5 0 01-.5.5H4a.5.5 0 01-.5-.5V4a.5.5 0 01.5-.5zM2 4a2 2 0 012-2h8a2 2 0 012 2v8a2 2 0 01-2 2H4a2 2 0 01-2-2V4zm6 7a.75.75 0 01-.75-.75v-1.5h-1.5a.75.75 0 010-1.5h1.5v-1.5a.75.75 0 011.5 0v1.5h1.5a.75.75 0 010 1.5h-1.5v1.5A.75.75 0 018 11z"
			/>
		</svg>
	);
}
export function FileDeletion({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4 3.5h8a.5.5 0 01.5.5v8a.5.5 0 01-.5.5H4a.5.5 0 01-.5-.5V4a.5.5 0 01.5-.5zM2 4a2 2 0 012-2h8a2 2 0 012 2v8a2 2 0 01-2 2H4a2 2 0 01-2-2V4zm3.75 3.25a.75.75 0 000 1.5h4.5a.75.75 0 000-1.5h-4.5z"
			/>
		</svg>
	);
}
export function History({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4.806.665A8 8 0 11.612 11.07a.75.75 0 111.385-.575A6.5 6.5 0 102.523 4.5H4.25a.75.75 0 010 1.5H0V1.75a.75.75 0 011.5 0v1.586A8 8 0 014.806.666zM8 3a.75.75 0 01.75.75v3.94l2.034 2.034a.75.75 0 11-1.06 1.06L7.47 8.53l-.22-.22V3.75A.75.75 0 018 3z"
			/>
		</svg>
	);
}
export function Related({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M9.929 3.132a2.078 2.078 0 112.94 2.94l-.65.648a.75.75 0 001.061 1.06l.649-.648a3.579 3.579 0 00-5.06-5.06L6.218 4.72a3.578 3.578 0 000 5.06.75.75 0 001.061-1.06 2.078 2.078 0 010-2.94L9.93 3.132zm-.15 3.086a.75.75 0 00-1.057 1.064c.816.81.818 2.13.004 2.942l-2.654 2.647a2.08 2.08 0 01-2.94-2.944l.647-.647a.75.75 0 00-1.06-1.06l-.648.647a3.58 3.58 0 005.06 5.066l2.654-2.647a3.575 3.575 0 00-.007-5.068z"
			/>
		</svg>
	);
}
export function Folder({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M1.5 4V2.5h4.697l1 1.5H1.5zM0 4V2a1 1 0 011-1h5.465a1 1 0 01.832.445l1.667 2.5.034.055H15a1 1 0 011 1v8a1 1 0 01-1 1H1a1 1 0 01-1-1V4zm1.5 1.5v7h13v-7h-13z"
			/>
		</svg>
	);
}
export function TaskDone({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3 13.5a.5.5 0 01-.5-.5V3a.5.5 0 01.5-.5h9.25a.75.75 0 000-1.5H3a2 2 0 00-2 2v10a2 2 0 002 2h10a2 2 0 002-2V9.75a.75.75 0 00-1.5 0V13a.5.5 0 01-.5.5H3zm12.78-8.82a.75.75 0 00-1.06-1.06L9.162 9.177 7.289 7.241a.75.75 0 10-1.078 1.043l2.403 2.484a.75.75 0 001.07.01L15.78 4.68z"
			/>
		</svg>
	);
}
export function TaskList({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M4.78 3.28a.75.75 0 00-1.06-1.06L1.75 4.19l-.47-.47A.75.75 0 00.22 4.78l1 1a.75.75 0 001.06 0l2.5-2.5zM6 3.75A.75.75 0 016.75 3h8.5a.75.75 0 010 1.5h-8.5A.75.75 0 016 3.75zM6 8a.75.75 0 01.75-.75h8.5a.75.75 0 010 1.5h-8.5A.75.75 0 016 8zm.75 3.5a.75.75 0 000 1.5h8.5a.75.75 0 000-1.5h-8.5zm-1.97-1.28a.75.75 0 010 1.06l-2.5 2.5a.75.75 0 01-1.06 0l-1-1a.75.75 0 111.06-1.06l.47.47 1.97-1.97a.75.75 0 011.06 0z"
			/>
		</svg>
	);
}
export function Release({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path d="M10.617 5.353a.75.75 0 011.034-.238l1.88 1.176A1 1 0 0114 7.14v4.833c0 .352-.185.678-.487.859l-5 2.987c-.316.188-.71.188-1.026 0l-5-2.987a1.001 1.001 0 01-.487-.86V7.14a1 1 0 01.47-.848l1.879-1.176a.75.75 0 01.796 1.271l-.958.599L8 9.263l3.813-2.278-.958-.599a.75.75 0 01-.238-1.033zM3.5 11.687l3.75 2.24v-3.365L3.5 8.322v3.365zm5.25-1.125v3.365l3.75-2.24V8.322l-3.75 2.24zM7.6.127a1 1 0 01.8 0l.124.065 3.12 1.92a.751.751 0 01-.787 1.277L8.75 2.092V6.25a.75.75 0 01-1.5 0V2.092L5.145 3.39a.751.751 0 01-.788-1.277l3.12-1.92L7.6.128z" />
		</svg>
	);
}
export function Repository({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path d="M8.72 9.22a.75.75 0 111.06 1.06L8.06 12l1.72 1.72a.75.75 0 11-1.06 1.06L5.94 12l2.78-2.78zm3.44 0a.75.75 0 011.06 0L16.002 12l-2.78 2.78a.75.75 0 01-1.06-1.06L13.88 12l-1.72-1.72a.75.75 0 010-1.06zM6.59 1.008a1 1 0 01.708.437l1.667 2.5c.012.018.02.037.031.055h5.755c.69 0 1.25.56 1.25 1.25v2a.75.75 0 01-1.5 0V5.5h-13v7h2.75a.75.75 0 010 1.5h-3A1.25 1.25 0 010 12.75V2a1 1 0 011-1h5.465l.124.008zM1.5 4h5.697l-1-1.5H1.5V4z" />
		</svg>
	);
}
export function Schedule({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path d="M12.5 9a3.5 3.5 0 110 7 3.5 3.5 0 010-7zm-1-8a.75.75 0 01.75.75V3H14a1 1 0 011 1v3.25a.747.747 0 01-1.454.25H2.5v6h4.75a.75.75 0 010 1.5H2a1 1 0 01-1-1V4a1 1 0 011-1h2.25V1.75a.75.75 0 011.5 0V3h5V1.75A.75.75 0 0111.5 1zm1 9.5a2 2 0 100 4 2 2 0 000-4zm0 1a1 1 0 110 2 1 1 0 010-2zM2.5 6h11V4.5h-11V6z" />
		</svg>
	);
}
export function Tests({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M3.75 1a.75.75 0 01.75.75v9.75h9.75a.75.75 0 010 1.5H4.5v1.25a.75.75 0 01-1.5 0V13H1.75a.75.75 0 010-1.5H3V1.75A.75.75 0 013.75 1zm9.75 4.75a.75.75 0 00-1.5 0v3.5a.75.75 0 001.5 0v-3.5zM9.75 3a.75.75 0 01.75.75v5.5a.75.75 0 01-1.5 0v-5.5A.75.75 0 019.75 3zM7.5 7.75a.75.75 0 00-1.5 0v1.5a.75.75 0 001.5 0v-1.5z"
			/>
		</svg>
	);
}
export function Package({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path
				fillRule="evenodd"
				clipRule="evenodd"
				d="M5.72 2.5L2.92 6h4.33V2.5H5.72zm3.03 0V6h4.33l-2.8-3.5H8.75zm-6.25 11v-6h11v6h-11zM5.48 1a1 1 0 00-.78.375L1.22 5.726a1 1 0 00-.22.625V14a1 1 0 001 1h12a1 1 0 001-1V6.35a1 1 0 00-.22-.624l-3.48-4.35A1 1 0 0010.52 1H5.48z"
			/>
		</svg>
	);
}

export function Job({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<path d="M5 3a5 5 0 014.943 4.252A.764.764 0 0110 7.25h3.19l-.97-.97a.75.75 0 111.06-1.06L16.06 8l-2.78 2.78a.75.75 0 11-1.06-1.06l.97-.97H10c-.02 0-.038-.002-.057-.003A5 5 0 115 3zm0 1.5a3.5 3.5 0 100 7 3.5 3.5 0 000-7zM5 6a2 2 0 110 4 2 2 0 010-4z" />
		</svg>
	);
}

export function StatusCanceledBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<path d="M8.171 5.971l7.7 7.7a.76.76 0 010 1.1l-1.1 1.1a.76.76 0 01-1.1 0l-7.7-7.7a.76.76 0 010-1.1l1.1-1.1a.76.76 0 011.1 0" />
		</svg>
	);
}

export function StatusCreatedBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<circle cx="11" cy="11" r="5.107" />
		</svg>
	);
}

export function StatusFailedBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<path d="M11 9.38L8.798 7.178a.455.455 0 00-.65.006l-.964.965a.462.462 0 00-.006.65L9.38 11l-2.202 2.202a.455.455 0 00.006.65l.965.964a.462.462 0 00.65.006L11 12.62l2.202 2.202a.455.455 0 00.65-.006l.964-.965a.462.462 0 00.006-.65L12.62 11l2.202-2.202a.455.455 0 00-.006-.65l-.965-.964a.462.462 0 00-.65-.006L11 9.38z" />
		</svg>
	);
}

export function StatusManualBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<path d="M16.5 11.99v-1.98l-1.238-.206c-.068-.273-.206-.546-.412-.956l.756-1.025-1.444-1.435-1.03.752a3.686 3.686 0 00-.963-.41L12.03 5.5h-1.994l-.206 1.23c-.343.068-.618.205-.962.41l-1.031-.752-1.444 1.435.687 1.025c-.206.341-.275.615-.412.956L5.5 9.941v1.981l1.237.205c.07.342.207.615.413.957l-.688 1.025 1.444 1.434 1.032-.683c.274.137.618.274.962.41l.206 1.23h2.063l.206-1.23c.344-.068.619-.205.963-.41l1.03.752 1.444-1.435-.756-1.025c.207-.341.344-.683.413-.956l1.031-.205zM11 13.017c-1.169 0-2.063-.889-2.063-2.05 0-1.162.894-2.05 2.063-2.05s2.063.888 2.063 2.05c0 1.161-.894 2.05-2.063 2.05z" />
		</svg>
	);
}

export function StatusPendingBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<path d="M7.386 8.329c0-.315.157-.472.471-.472h1.414c.315 0 .472.157.472.472v5.342c0 .315-.157.472-.472.472H7.857c-.314 0-.471-.157-.471-.472V8.33m4.714 0c0-.315.157-.472.471-.472h1.415c.314 0 .471.157.471.472v5.342c0 .315-.157.472-.471.472H12.57c-.314 0-.471-.157-.471-.472V8.33" />
		</svg>
	);
}

export function StatusPreparingBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 16 16"
			fill="currentColor"
		>
			<g fillRule="evenodd">
				<circle cx="8" cy="8" r="2" />
				<circle cx="14" cy="8" r="2" />
				<circle cx="2" cy="8" r="2" />
			</g>
		</svg>
	);
}

export function StatusRunningBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<path d="M11 4.714c3.457 0 6.286 2.829 6.286 6.286 0 3.457-2.829 6.286-6.286 6.286-2.043 0-3.929-1.1-5.186-2.672L11 11V4.714" />
		</svg>
	);
}

export function StatusScheduledBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<path d="M10.78 16.17a5.39 5.39 0 110-10.78 5.39 5.39 0 010 10.78zm0-1.54a3.85 3.85 0 100-7.7 3.85 3.85 0 000 7.7z" />
			<rect x="10.01" y="7.7" width="1.54" height="3.85" rx=".767" />
			<rect x="10.01" y="10.01" width="3.08" height="1.54" rx=".767" />
		</svg>
	);
}

export function StatusSkippedBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<path d="M14.072 11.063l-2.82 2.82a.46.46 0 00-.001.652l.495.495a.457.457 0 00.653-.001l3.7-3.7a.46.46 0 00.001-.653l-.196-.196a.453.453 0 00-.03-.033l-3.479-3.479a.464.464 0 00-.654.007l-.548.548a.463.463 0 00-.007.654l2.886 2.886z" />
			<path d="M10.08 11.063l-2.819 2.82a.46.46 0 00-.002.652l.496.495a.457.457 0 00.652-.001l3.7-3.7a.46.46 0 00.002-.653l-.196-.196a.453.453 0 00-.03-.033l-3.48-3.479a.464.464 0 00-.653.007l-.548.548a.463.463 0 00-.007.654l2.886 2.886z" />
		</svg>
	);
}

export function StatusSuccessBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<path d="M9.866 12.095l-1.95-1.95a.462.462 0 00-.647.01l-.964.964a.46.46 0 00-.01.646l3.013 3.014a.787.787 0 001.106.008l.425-.425 4.854-4.853a.462.462 0 00.002-.659l-.964-.964a.468.468 0 00-.658.002l-4.207 4.207z" />
		</svg>
	);
}

export function StatusWarningBorderless({ size = 16, className }: Props) {
	return (
		<svg
			aria-hidden="true"
			width={size}
			height={size}
			className={className}
			viewBox="0 0 22 22"
			fill="currentColor"
		>
			<path d="M9.429 5.5c0-.471.314-.786.785-.786h1.572c.471 0 .785.315.785.786v6.286c0 .471-.314.785-.785.785h-1.572c-.471 0-.785-.314-.785-.785V5.5m0 9.429c0-.472.314-.786.785-.786h1.572c.471 0 .785.314.785.786V16.5c0 .471-.314.786-.785.786h-1.572c-.471 0-.785-.315-.785-.786v-1.571" />
		</svg>
	);
}
