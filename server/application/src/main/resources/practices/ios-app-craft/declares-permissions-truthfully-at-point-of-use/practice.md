---
format: hephaestus.practice/1
name: Declare permissions truthfully and ask at the point of use
kind: scm.pull_request
group: ios-app-craft
reviewOn:
  events:
    - scm.pull_request.opened
    - scm.pull_request.ready
    - scm.pull_request.synchronized
  state: {}
appliesWhen:
  anyOf:
    - changedPath:
        - "**/*.h"
        - "**/*.m"
        - "**/*.mm"
        - "**/*.swift"
  otherwise: the change touches no Swift or Objective-C source file
about: AUTHOR
reads:
  contract: 3.0.0
  sources:
    - source: scm.pull-request.diff
      need: COMPLETE
    - source: scm.repository.tree
      need: OPTIONAL
reviewedBy:
  by: HEPHAESTUS
  limits: []
lineNotes: true
guidance:
  whyItMatters: Access that requires a usage description cannot be authorized without one. A specific explanation and a request made when the feature needs access help users make an informed choice. The declaration and the request belong to the feature.
  whatGoodLooksLike: When a change adds a capability that needs the user's permission, the `Info.plist` usage description arrives in the same change, says truthfully what the app does with the access, and the permission is requested where the feature needs it, not at launch.
  goingWell: Permissions say truthfully why and are asked for in use
  visualAlt: Asked at launch, a camera prompt that says only “Access needed” leaves the user guessing why. Asked when needed, after the user taps Scan, a camera prompt that says “To scan receipts” lets the user see why.
---
Review this practice against the captured change: the added and removed lines and the surrounding code the practice names. Leads from a practice script are starting points to inspect, never conclusions. Cite the old or new line coordinates of the diff; do not claim to have compiled or executed the change.

---

REVIEW FOCUS: a capability that needs the user's permission arriving with a truthful usage description and a request made where the feature needs it.

## The standard
Judge the permission-bearing capabilities this change adds against three facts. (1) Declaration: when the platform requires usage-description keys for the access actually requested, the matching keys are present in `Info.plist`, `project.yml` or the target's build settings. Determine the keys from the actual authorization API and deployment target, not an import or one fixed key per framework. For example, modern EventKit full or write-only calendar access uses the corresponding `NSCalendarsFullAccessUsageDescription` or `NSCalendarsWriteOnlyAccessUsageDescription`; legacy calendar APIs differ. Notification authorization needs no usage-description key, and the system photo picker needs no full-library authorization. (2) Truth: the description names what the app does with the access, not a placeholder ("needed", "for the app", an empty string). (3) Point of use: the authorization request (`requestWhenInUseAuthorization`, `requestAuthorization`, `PHPhotoLibrary.requestAuthorization`, …) is made from the feature that needs it, not from launch before the feature is reached. A root view can be that feature. Its `onAppear` is not early access when the view presents the feature that needs authorization. Judge added capabilities; an existing one the change did not touch is not this change's.

## Applicability
This is a gate. Record DOES_NOT_APPLY, name the fact, and stop when the change adds no permission-bearing capability: no added permission-requiring access through `CoreLocation`, direct photo-library APIs, `AVFoundation` capture, `UserNotifications`, `EventKit`, `Contacts`, `HealthKit`, `AppTrackingTransparency` or an authorization request. `SwiftUI`'s `PhotosPicker` or `PHPickerViewController` alone needs no full-library permission and is not the applicability; an import alone does not establish restricted access.

## Sources
1. The diff (`work/change/diff.patch`) with the file list (`work/change/files.json`): the added capability code, authorization requests, and usage-description keys in `Info.plist`, `project.yml` or `*.pbxproj`. It establishes what was added where. It never establishes what the app already declared.
2. The checkout (`<repositoryRoot>`): the existing `Info.plist`/`project.yml` for a key the change relies on but did not add, and the call site of the request. Read it to complete the picture; a key present there satisfies the declaration.
3. The leads from the practice script below these criteria: the permission-related references, requests and usage keys it found, as leads, never conclusions.
If the diff is truncated where the capability is added, or the project's plist is unreadable, report a collection gap and record no result.

## Judge
Enumerate the added capabilities first, then assess the standard.
- MET: every added permission-requiring capability has a truthful usage key when required (in the change or checkout), and authorization is requested at the point of use. Quote the required key and request, or name the platform exemption.
- NOT_MET: the key is present but the description is a placeholder, or the request runs before the feature that needs it is reached. Quote the description or the request site.
- NOT_MET: an added capability requires a usage key but has none anywhere in the change or the checkout. Quote the capability line and say where you looked.
- COULD_NOT_DETERMINE: the usage keys live in a build setting or generated file the checkout does not carry; name it.
One result per practice per review, on the single most consequential capability when there are several.

## Severity
NOT_MET only; never above MAJOR on this alone — non-blocking. MINOR, the usual band: a placeholder description, or a request made one screen early. MAJOR: a capability whose required usage key is missing everywhere, so its access cannot be authorized, or a request made at launch for a feature the user has not reached. Identical evidence yields identical severity.

## Grounding
Quote the `[L<n>]` capability or request line and the plist/project key as written. Never claim a key is missing without stating the files scanned; never claim a request site is launch without the call chain that reaches it.

## Defer
Over-broad permissions and insecure defaults belong to `avoids-insecure-defaults-and-over-broad-permissions`. Here only: is the permission declared truthfully and asked for at the point of use?
