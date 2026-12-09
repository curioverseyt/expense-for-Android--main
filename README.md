# Automatic Expense Tracker (Android + Web)

A local-first Android expense tracker with optional Supabase cloud sync and a Next.js web dashboard. Automatically captures payments from UPI apps (GPay, PhonePe, Paytm, BHIM, Amazon Pay, CRED, WhatsApp Pay, Jupiter, Fi, Slice, Navi, Super.money, bank apps) and bank debit SMS alerts, deduplicates overlapping alerts, classifies spending into categories, and remembers your custom merchant rules.

## What is included
- `android/`: Native Kotlin + Jetpack Compose app:
  - **Local-first SQLite database (`ExpenseDatabase.kt`)**: Works offline and immediately out of the box without requiring cloud setup.
  - **Automatic UPI & Bank Capture (`PaymentNotificationListener.kt`, `BankSmsReceiver.kt`, `TransactionParser.kt`)**: Parses payments from GPay, PhonePe, Paytm, BHIM, Amazon Pay, CRED, WhatsApp Pay, Jupiter, Fi, Slice, Navi, MobiKwik, Freecharge, Samsung Pay, and bank apps/SMS, while ignoring incoming credits, refunds, OTPs, failed transactions, and collect requests.
  - **Cross-source deduplication**: When both a UPI app notification and a bank debit SMS arrive within 3 minutes for the same amount, they merge into a single transaction keeping the cleanest merchant name and UPI ID.
  - **Smart Classification + Learned Memory (`CategoryClassifier.kt`)**: Categorizes into `Food & Groceries`, `Dining`, `Transport`, `Fuel`, `Shopping`, `Bills`, `Medical`, `Entertainment`, `Transfers`, or `Other`. Whenever you recategorize an unknown merchant or UPI ID, the app remembers that rule for future payments and updates pending `needs_review` entries.
  - **Spending Breakdown UI (`MainActivity.kt`)**: Overview tab with Today/Week/Month/All Time totals, "Where you spent it" category breakdown bars, top merchants, searchable/filterable expense list, one-tap review & categorize dialog, voice/manual entry, and built-in payment simulator for testing.
  - **Optional Cloud Sync (`SyncManager.kt`)**: Automatically syncs local expenses and edits to Supabase when signed in.
- `web/`: Next.js App Router dashboard with category breakdown, top merchants, filters, inline category editing, and Supabase email/password auth.
- `web/supabase/schema.sql`: `transactions` and `merchant_rules` tables, indexes, and RLS policies.

## 1. Run on Android (works offline out of the box)
1. Open the `android` folder in Android Studio (Giraffe or newer).
2. Build and install on your Android phone (Android 8+ / API 26+).
3. Open the **Setup** tab in the app:
   - Enable **Notification Access** for automatic UPI & bank app capture.
   - Optionally grant **Bank SMS Capture** as a fallback when an app suppresses notifications.
   - Use **Test Payment Parser & Classifier** to simulate GPay/PhonePe/HDFC alerts immediately.

## 2. Optional: Enable Supabase Cloud Sync + Web Dashboard
1. Create a project at https://supabase.com.
2. Open the SQL Editor and run `web/supabase/schema.sql`.
3. In Project Settings > API, copy your Project URL and anon/public key.
4. For Android sync: edit `android/app/src/main/res/values/strings.xml` and set `supabase_url` and `supabase_anon_key`, rebuild, and sign in from the **Setup** tab.
5. For the Web dashboard:
```bash
cd web
cp .env.example .env.local
# Fill NEXT_PUBLIC_SUPABASE_URL and NEXT_PUBLIC_SUPABASE_ANON_KEY
npm install
npm run dev
```
Open http://localhost:3000 and sign in with the same account.

## Important limitations & privacy
- Automatic capture depends on the payment or bank app posting a readable notification or SMS.
- Notification and SMS permissions are opt-in and stay on-device unless you configure and sign in to Supabase sync.
- Google Play Store releases have strict policies around `RECEIVE_SMS`; for Play Store distribution, consider notification-only capture.
- Never embed the Supabase service-role key in the Android app or web client; only the public anon key belongs in client apps with RLS enabled.
