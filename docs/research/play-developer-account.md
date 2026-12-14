# A new Play developer account: what it needs before it can sell Settee

Research notes, 2026-12-14, for #829 (map #827). Question: what does a new **personal** Google Play
developer account, held by a UK resident, need before it can publish a paid app to production; how
does that compare with an organisation account; and what does Android developer verification mean
for the free GitHub/Downloader build?

Sources are Google's own: Play Console Help, the Android developer verification pages on
developer.android.com and the Android Developers Blog, read on 2026-12-14. Each claim links to the
page it came from. Where no Google page settles a point, the note says so and marks the gap.

## Summary

1. **Fee:** a one-off US$25, by card (no prepaid cards), not refunded if the identity details are
   rejected. ([6112435](https://support.google.com/googleplay/android-developer/answer/6112435))
2. **Verification for a personal account:** an official government identity document; legal name
   and address (from the Google payments profile); a developer email confirmed by 6-digit code; a
   verified contact email and phone (not shown publicly); and proof of access to a **real Android
   phone** through the Play Console mobile app. No app can be submitted until the account is
   verified. Google gives no turnaround time for identity checks.
   ([10841920](https://support.google.com/googleplay/android-developer/answer/10841920),
   [6112435](https://support.google.com/googleplay/android-developer/answer/6112435))
3. **Closed testing before production (personal accounts made after 13 November 2023):** at least
   **12 testers opted in** to a closed test, **continuously for the preceding 14 days**, then an
   application for production access answering questions about the test, the app and its
   readiness. Review "usually takes seven days or less".
   ([14151465](https://support.google.com/googleplay/android-developer/answer/14151465))
4. **Personal vs organisation:** an organisation account needs a **D-U-N-S number**, an official
   organisation document, a verified website and a public phone number, and shows its legal address
   and phone. A personal account that **monetises shows its full address** on Google Play anyway.
   Google's help says the testing requirement is for personal accounts. No Google page says whether
   a UK sole trader can hold an organisation account (see below).
5. **Trader status (new since this was last looked at):** every account must declare trader or
   non-trader under EEA and UK law; new accounts declare at sign-up. Selling a paid app is one of
   Google's listed trader signals. An individual trader's **phone number and address are shown**.
   Existing accounts must declare by 1 February 2027; new user-facing details start on 1 March 2027.
   ([17594752](https://support.google.com/googleplay/android-developer/answer/17594752))
6. **Android developer verification and the sideload build:** in force since 30 September 2026 only
   for installs from seven named stores in Brazil, Indonesia, Singapore and Thailand. The **global
   rollout starts in January 2027** and will "gradually expand" to **all installation sources** on
   certified devices "over several months". When it reaches the UK, the GitHub/Downloader APK of
   `uk.neutraltone.settee` will only install normally on certified devices (phones, tablets, and
   probably Google TV) if that package and the key that signs it are registered to a verified
   developer. Fire TV is not a certified Android device, so it is not covered. A Play account is the
   place to do that registration, which ties the GitHub build's package and key to the Play account.
   ([blog, 19 Nov 2026](https://developer.android.com/blog/posts/android-developer-verification-2027),
   [guides](https://developer.android.com/developer-verification/guides))

## Registration fee

- "US$25 one-time registration fee", by Mastercard, Visa, American Express or Visa Electron;
  prepaid cards are not accepted.
  ([6112435](https://support.google.com/googleplay/android-developer/answer/6112435))
- If the identity information is invalid, the fee is not refunded (same page).
- To sell a paid app the account also needs a linked **Google payments profile**. The UK supports
  both developer and merchant registration, default currency GBP.
  ([9306917](https://support.google.com/googleplay/android-developer/answer/9306917),
  [7161426](https://support.google.com/googleplay/android-developer/answer/7161426))
  A Play Console account and a payments profile can be linked only once and not changed afterwards
  ([3092739](https://support.google.com/googleplay/android-developer/answer/3092739)), so the profile
  should be the one the owner means to keep. PO boxes are not accepted as the address
  ([7161426](https://support.google.com/googleplay/android-developer/answer/7161426)).

## Identity, address and device verification

From [Verify your developer identity information (10841920)](https://support.google.com/googleplay/android-developer/answer/10841920)
and [Required information (13628312)](https://support.google.com/googleplay/android-developer/answer/13628312?hl=en-GB):

| Item | Personal | Organisation | Shown on Google Play? |
|---|---|---|---|
| Legal name and address | From the payments profile, checked against an "Official government identity document" | D-U-N-S, organisation name and address, plus ID and an official organisation document | Personal: name and country; **full address once the account monetises**. Organisation: name, D-U-N-S, legal address |
| Developer email | Verified with a 6-digit code | Same | Yes |
| Developer phone | Not required (Korea aside) | Required and verified | Organisation: yes. Personal: only with trader status |
| Website | Optional | Required, verified | If given |
| Contact email and phone for Google | Required, verified | Required, verified (plus contact name) | No |
| Real Android device | Must verify access through the Play Console mobile app | Not required | No |

- "If you monetise on Google Play, Google displays your full address."
  ([13628312](https://support.google.com/googleplay/android-developer/answer/13628312?hl=en-GB))
  For a paid Settee, the owner's home address would be public unless a different legal address is
  used. Google's pages give no way round this for a monetising personal account.
- The device check needs an Android **phone or tablet** that runs the Play Console app; the Fire TV
  Stick will not do (it has no Play Store). The page asks for "a real Android mobile device"
  ([10841920](https://support.google.com/googleplay/android-developer/answer/10841920)).
- Apps can't be submitted for review until the account is verified (same page). No page states how
  long the identity check takes.

## Closed testing before production

All from [App testing requirements for new personal developer accounts (14151465)](https://support.google.com/googleplay/android-developer/answer/14151465):

- Applies to "personal developer accounts created after November 13, 2023".
- The test must be a **closed test** (not internal, not open).
- **At least 12 testers** must be opted in at the moment of applying, and must have been
  "opted in continuously for the preceding 14 days". Opting out and back in restarts that tester's
  14 days.
- An opted-in tester is a Google account on the closed test's tester list that has accepted the
  opt-in link. Google's page does not say testers must open or keep the app installed, but the
  application asks how they used it, so in practice they should install it and use it.
- The production access form asks, in three sections:
  - **The closed test:** how easy it was to recruit testers, whether they used every feature and
    behaved like real users, and a summary of their feedback and how it was gathered.
  - **The app:** intended audience, value to users, expected installs in the first year.
  - **Production readiness:** what changed because of the test, and how readiness was judged.
- "Review usually takes seven days or less, but can occasionally take longer."

For Settee this means a realistic minimum of about three weeks from the first closed test release to
production: 14 days of testing plus up to 7 of review, on top of the identity check and the app's
own review. Twelve real people with Android phones or Google TV devices are needed: Fire TV owners
can't install from a Play closed test.

## Personal or organisation account

- Google's rule of thumb: personal "if your account is for personal use", organisation "if you're
  creating an account for an organization or business". Both have "the same core functionality" and
  both can monetise.
  ([13634885](https://support.google.com/googleplay/android-developer/answer/13634885))
- An organisation must provide a **D-U-N-S number**; Dun & Bradstreet issues it free, and Google
  warns against paid middlemen (same page). Getting one "can take up to 28 days"
  ([verification FAQ](https://developer.android.com/developer-verification/guides/faq)).
- Organisation accounts also need an organisation document, a website verified in Google Search
  Console, and a public phone number
  ([10841920](https://support.google.com/googleplay/android-developer/answer/10841920),
  [guides](https://developer.android.com/developer-verification/guides)).
- **Testing requirement:** Google's page scopes it to personal accounts
  ([14151465](https://support.google.com/googleplay/android-developer/answer/14151465)), so an
  organisation account skips the 12-tester, 14-day closed test.
- **UK sole trader:** no Google page addresses it. Answers in the Play developer community (not
  official) say a sole trader is not a separate legal entity, so a personal account usually fits, and
  an organisation account needs a D-U-N-S number in the business's name. Whether D&B will issue one to
  an unincorporated UK sole trader is D&B's call, not Google's; this note did not check D&B. A
  limited company would qualify plainly but is a much bigger step than the ticket's scope.
- **What each exposes:** with a paid app, both show a full postal address. The organisation account
  also shows a phone number and D-U-N-S; the personal one shows a phone only if the account declares
  trader status, which a seller of a paid app likely has to (next section). The privacy difference
  between the two is therefore small for Settee.

## Trader status (EEA and UK)

From [Trader status declaration (17594752)](https://support.google.com/googleplay/android-developer/answer/17594752):

- Every active account must declare trader or non-trader under EEA and UK law, "regardless of where
  apps are targeted or distributed". New accounts declare at creation; existing ones by
  **1 February 2027**, or risk update blocks and removal.
- Google's trader signals include remuneration from paid apps or in-app purchases on a regular or
  commercial basis. Google says it "cannot make legal determinations" and suggests a legal
  professional if unsure.
- For an individual trader, a **phone number and address** are displayed. From **1 March 2027**,
  users in the EEA and UK also see the trader's developer name under "Offered by".

Selling Settee for about £30 is very likely trading; the owner should plan on declaring as a trader
and on a public phone number. A separate phone number (and, if wanted, a business address that is
not a PO box) is worth sorting out before sign-up.

## Android developer verification and the sideload build

### What is in force today (14 December 2026)

- Since **30 September 2026**, certified devices running Android 8 or later check that apps installed
  from seven named stores (Google Play, Galaxy Store, HONOR, OPPO, Transsion, vivo, Xiaomi) are
  registered to a verified developer, but **only for users in Brazil, Indonesia, Singapore and
  Thailand** ([guides](https://developer.android.com/developer-verification/guides),
  [FAQ](https://developer.android.com/developer-verification/guides/faq)).
- Sideloaded installs are not checked anywhere yet: "if users sideload your app directly, these new
  verification requirements won't apply to your app yet"
  ([FAQ](https://developer.android.com/developer-verification/guides/faq)).
- For distribution outside Play, enforcement in that first phase applies "only to mobile and tablet
  form factors" (same FAQ).
- Every app **on Google Play** must already have its package registered; Play does this
  automatically when an app is created in Play Console
  ([Play Console guide](https://developer.android.com/developer-verification/guides/google-play-console)).
- Installing with `adb` is never checked, so the debug and PR builds the owner side-loads by adb are
  unaffected ([FAQ](https://developer.android.com/developer-verification/guides/faq)).

### What is scheduled

- "Our global rollout will begin in January 2027", starting with the same seven stores, and will
  "gradually expand to all countries to cover all installation sources on certified Android devices
  over several months"
  ([blog, 19 November 2026](https://developer.android.com/blog/posts/android-developer-verification-2027)).
  No date is given for the UK or for browser and file-manager installs.
- Once that reaches the UK, an unregistered APK installs on a certified device only through the
  **advanced flow**: developer options, a check that nobody is coaching the user, a restart, a
  one-day wait, then "Install Anyway" on each unverified app. Updates to an unregistered app fail
  unless the advanced flow is still on
  ([FAQ](https://developer.android.com/developer-verification/guides/faq)).
- No Google page yet says whether TV form factors will be enforced for off-Play installs after the
  first phase. The FAQ's "mobile and tablet" limit is stated only for the 30 September phase, and
  the guides say requirements apply on a certified device "regardless of your app's download source".
  Plan on Google TV being covered eventually.

### Which devices

- Checks run on **certified Android devices** and arrive through Google Play services
  ([guides](https://developer.android.com/developer-verification/guides),
  [FAQ](https://developer.android.com/developer-verification/guides/faq)).
- Amazon is not on Google's certified partner list
  ([android.com/certified/partners](https://www.android.com/certified/partners/)) and Fire TV has no
  Google Play services, so **Fire TV is outside the scheme**: the Downloader install on a Fire TV
  Stick, Settee's main target, should not change. That conclusion is inferred from those two facts;
  no Google page names Fire TV.

### Does it tie the GitHub build to the Play account?

Yes, if the owner registers it, and a Play developer is told to do so through Play Console:

- "If you distribute apps both on and off Google Play", use the existing Play Console account, which
  can register apps distributed outside Play
  ([guides](https://developer.android.com/developer-verification/guides)). Identity verification for
  Play already satisfies developer verification
  ([Play Console guide](https://developer.android.com/developer-verification/guides/google-play-console)).
- A package name can carry several signing keys
  ([FAQ](https://developer.android.com/developer-verification/guides/faq)). In Play Console, a
  further key is added on the Android developer verification page by its SHA-256 fingerprint, and
  Google may ask for proof: a snippet put in `adi-registration.properties` in the app's assets, built
  into a release APK signed with that key and uploaded
  ([16762301](https://support.google.com/googleplay/android-developer/answer/16762301?hl=en-GB)).
- Registering an **existing** package name needs proof of a known private key. If several keys have
  installs, the key with over half of known installs has priority; keys with 50 or more installs
  are eligible; others must ask Google, who may refuse
  ([16761053](https://support.google.com/googleplay/android-developer/answer/16761053?hl=en-GB)).
- If Settee on Play uses the same package, `uk.neutraltone.settee`, with Play App Signing, Play
  registers it under Google's app signing key. The GitHub release key is then a second key on the
  same package and needs adding as above. The GitHub release key has installs already (one viewer
  at least), so registering it early, before any other key gathers installs, is the safe order.
- A lost signing key can't be registered ([FAQ](https://developer.android.com/developer-verification/guides/faq)):
  the GitHub release keystore must stay backed up.
- The alternatives are a separate **Android Developer Console** account for off-Play apps only (the
  same US$25 fee and ID check) or a **limited distribution** account (no ID, no fee, up to 50
  named devices), which does not suit a public download
  ([FAQ](https://developer.android.com/developer-verification/guides/faq),
  [guides](https://developer.android.com/developer-verification/guides)). Using a different package
  name for the Play build would avoid sharing a package across two keys, but would not remove the
  need to register the GitHub one.

## Open questions

- Whether D&B issues a D-U-N-S number to an unincorporated UK sole trader (check D&B directly).
- When the global rollout reaches the UK, and whether TV form factors are enforced for off-Play
  installs. Watch the [developer verification page](https://developer.android.com/developer-verification).
- How long Google's identity check takes: no Google page states it.

## Checklist for creating the account later

Before starting:

1. Pick a Google account to own the developer account for good (a dedicated one is simpler to hand
   over or share later).
2. Have a valid photo ID (passport or driving licence) in the same legal name as the card and the
   payments profile.
3. Have a debit or credit card in that name (not prepaid) for the US$25 fee.
4. Decide on the public address and phone: a monetising personal account shows the full address,
   and a trader shows a phone number. No PO box.
5. Have an Android phone or tablet signed in to the same Google account with the Play Console app
   installed.
6. Line up at least 12 people with Android phones or Google TV devices (not Fire TV) and their Google
   account emails, willing to stay opted in for 14 days and to give feedback.
7. Back up the GitHub release keystore and note its SHA-256 fingerprint.

Sign-up:

8. Go to https://play.google.com/console/signup and choose **Personal** (unless a D-U-N-S number in
   the business's name already exists).
9. Enter the developer name (it can differ from the legal name), legal name and address, developer
   email, contact email and phone; confirm the emails and phone with the codes sent.
10. Declare trader status (trader, for a paid app) as part of sign-up.
11. Pay the US$25 fee.
12. Upload the ID when asked and wait for identity verification.
13. Verify device access in the Play Console mobile app on the Android phone.

Before a paid release:

14. Create the payments profile (Monetisation settings) with the same legal name and a physical
    address, and link it; the link can't be changed later.
15. Create the app in Play Console with the chosen package name (this registers it for developer
    verification), set it as paid, and complete the store listing and policy forms.
16. Upload a build to a **closed testing** track, add the 12 or more testers, send the opt-in link,
    and check each has opted in.
17. Keep at least 12 opted in for 14 unbroken days, collecting feedback as you go.
18. Apply for production access from the Dashboard and answer the three sections; allow about seven
    days for the review.
19. On the Android developer verification page, add the GitHub release key's SHA-256 to the package
    (or register the GitHub build's package) and complete the proof APK if asked, so the sideload
    build keeps installing normally on phones and Google TV once the 2027 rollout reaches the UK.
