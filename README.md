# Automatic Expense Tracker (Android + Web)

A starter MVP for capturing supported payment notifications/SMS into a private, multi-user Supabase database, with a Next.js web dashboard and native Android companion.

## What is included
- `web/`: Next.js App Router dashboard, Supabase email/password auth, transaction list and manual entry.
- `web/supabase/schema.sql`: tables, indexes, RLS policies and duplicate protection.
- `android/`: Kotlin Android app with email/password sign-in, notification listener, optional SMS receiver, manual expense entry and direct Supabase REST sync.

## Important limitations
- Automatic capture depends on the payment/bank app actually posting a readable notification or SMS. Some apps suppress, redact or change notification text. No app can reliably infer the purchased item (e.g. mutton) from a generic payment alert; merchant/category rules and user correction are provided as the next step.
- Android notification access and SMS access are powerful permissions. They are opt-in, visible to the user and should be used only for the user's own device. SMS permissions are subject to Google Play policy; for a Play Store release, review the current policy and consider using notification-only capture or a compliant SMS Retriever/user-consented import approach.
- Net banking and card transactions are captured only when the bank sends a supported notification/SMS. This app does not log into banks, scrape banking apps, or access bank credentials.
- This is a functional MVP starter, not a certified financial product. Test with small/low-risk transactions and review privacy/security before production.

## 1. Create Supabase project
1. Create a project at https://supabase.com.
2. Open SQL Editor and run `web/supabase/schema.sql`.
3. In Project Settings > API, copy Project URL and anon/public key.
4. In Authentication settings, enable Email provider. For easy local testing you may disable email confirmation; enable it for production.

## 2. Run the web app
```bash
cd web
cp .env.example .env.local
# Fill NEXT_PUBLIC_SUPABASE_URL and NEXT_PUBLIC_SUPABASE_ANON_KEY
npm install
npm run dev
```
Open http://localhost:3000. Deploy `web/` to Vercel and set the same environment variables in Vercel Project Settings. Set the project root directory to `web` if deploying this repository as-is.

## 3. Build Android app
1. Open the `android` folder in Android Studio (Giraffe or newer; Android Gradle Plugin will download as needed).
2. Edit `android/app/src/main/res/values/strings.xml`: set `supabase_url` and `supabase_anon_key`.
3. Build and install on your own Android phone.
4. Sign in with the same Supabase account used on web.
5. In the app, enable Notification Access. Enable SMS capture only if you understand and accept the permission implications.
6. Send a test payment notification or use the manual entry form.

The app targets Android 8+ (API 26+) and stores the Supabase session locally on-device. Never share the APK with embedded service-role keys; only the public anon key belongs in client apps. RLS protects user data.

## 4. Deploy and production hardening
- Keep Supabase RLS enabled. Never put the Supabase service-role key in the Android app or browser.
- Add privacy policy, data deletion/export, consent screens and Play policy review before public distribution.
- Add merchant/category rules and user correction workflows after testing real notifications from the banks/apps you use.
- Add offline retry queue, encrypted local storage, stronger transaction parsing, rate limits and monitoring before broad release.

## Supported capture format
The Android parser looks for an amount such as `Rs. 500`, `INR 500`, or `₹500` and common debit/payment keywords. Every capture is tagged with its source and stored as `needs_review` when category/item details are uncertain. Duplicate transaction fingerprints are ignored by a database unique constraint.
