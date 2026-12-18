# Subscription JSON export (Android preview)

Open a subscription's **⋮** menu and select **Скачать подписку**. Android 10+
saves a JSON document in Downloads directly. Android 8–9 opens the system Save
dialog. Nothing goes to the clipboard or to a network service.

The versioned document contains the selected subscription's installed profiles,
with complete JSON configurations retained as nested JSON where available. It
does not include the subscription URL, HWID, or other subscriptions. It is an
inspection/export format, not a new import format. The exported configurations
can still contain connection credentials; treat the file as private.

Local manually added profiles can be exported. A remote provider must explicitly
mark its configuration visible with `hide-settings: false` (or `0`), as an HTTP
response header or text subscription comment. Denial, ambiguous or unknown
policy, encrypted URLs, nested subscriptions and a failed refresh block export.
All responses contributing profiles must permit export. Existing subscriptions
have unknown policy until normally refreshed; the export action itself makes
no network request.
