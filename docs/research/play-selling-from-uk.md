# Selling a paid app on Google Play from the UK: fees, VAT, trader details and tax

Research notes, 2026-12-14, for #830 (map #827). Question: what does selling Settee on Google Play as
a one-off paid app (around £30), from the UK, as an individual's side income, involve? Payments
profile, VAT, Google's fee, trader status and income tax.

**This is research, not tax, legal or financial advice.** It reads what Google, HMRC and GOV.UK
publish and says where they leave a gap. Before relying on any of it, check the current pages and,
for the tax side, ask an accountant or HMRC. Google itself says it "cannot provide you with tax
advice" ([138000][vat]).

Every claim cites its page. Quotes are short fragments; the rest is paraphrase. Google's help pages
were read on 2026-12-14 in their en-GB versions. Where an answer comes from no primary source it says
so. The EU Digital Services Act text on EUR-Lex could not be fetched (the site served a bot
challenge), so the trader section rests on Google's own description of what it must collect and
show.

## Summary

1. **Account and payments profile:** a **personal** developer account can sell paid apps; it needs a
   Google payments profile in your legal name and address (no PO box), a bank account in the same
   country as the profile, a verified payment method, and the US **W-8BEN** filed from inside the
   profile. Payouts start on the **15th** of each month for the previous month's sales.
2. **VAT:** for purchases through Play's billing, **Google is the merchant of record in the UK** and
   charges and remits UK VAT; it does the same for the **EU** and for many other countries (and US
   sales tax). A non-registered UK seller owes no VAT on those sales. Prices are entered and shown
   **tax-inclusive** in the UK and EU. Two small catches: you "may need to self-assess" VAT on
   Google's fee (a reverse charge), and the fee counts towards the £90,000 registration threshold.
   Neither matters at side-income scale.
3. **Google's fee:** since **30 June 2026** UK, EEA and US sales use a new model. The first **$1M**
   of a developer's earnings each year pays **10% service fee + 5% billing fee = 15%** on the initial
   purchase of a paid app. Above $1M it is 20% (new installs) or 25% (existing) plus 5%. Whether the
   10% needs the old 15%-tier enrolment isn't stated; enrol in the account group anyway (it's free
   and still governs the rest of the world until 2027).
4. **Trader status:** every developer must declare trader or non-trader **by 1 February 2027**; the
   marketplace display changes start **1 March 2027**. Selling a paid app for profit is the first
   trader criterion Google lists, and falsely declaring non-trader is unlawful under the UCPD and the
   UK DMCCA. As a trader on a **personal** account, the listing shows your **legal name, country,
   developer email, full postal address and a phone number**, to users everywhere. (The full address
   is already shown today for any personal account that monetises.)
5. **Income tax:** Play sales are almost certainly **trading income** (a profit motive and repeated
   sales are two of HMRC's badges of trade). Gross trading income up to **£1,000** a tax year is
   covered by the trading allowance; above it you must register for Self Assessment by **5 October**
   after the tax year ends. Being employed doesn't remove the allowance (unless the employer is the
   customer); profits are taxed at your marginal rate on top of your salary.

## 1. The developer account and payments profile

**Personal or organisation account.** Google offers two account types, and both "can monetise on
Google Play using a payments profile" ([13634885][acct-type]). A personal account suits "a student,
hobbyist or amateur developer" and "you can earn money on Google Play" with it ([13634885][acct-type]).
An organisation account needs a D-U-N-S number ([13634885][acct-type]), and is compulsory only for
financial, health, VPN and government apps; an IPTV player is none of those.

**What a personal account needs** ([13628312][req-info]): a developer name (can differ from your
legal name), legal name, legal address, a contact email and phone for Google, a public developer
email, and the trader status declaration. Each contact channel is verified with a one-time password
and must keep working.

**The payments profile.** The developer account is linked to a Google payments profile "that
represents your real-world identity"; Google takes your legal name and address from it
([13628312][req-info]). To sell, "you must create a merchant account", and to get paid you configure
a payments profile ([13628312][req-info]). Google's merchant setup page is written for businesses but
asks for a legal name and physical address ("We don't allow you to use a PO box address"), a contact,
public support details, and a bank account "registered in the same country listed in your payments
profile" ([7161426][profile]). Developers using Play billing "must verify their payment method to
receive payouts" ([13628312][req-info]).

**US tax form.** Non-US merchants "must submit the Certificate of Foreign Status form (W-8BEN)" from
the payments profile (Manage account > Play apps settings > Monetisation settings > Payments profile >
"[your country] tax info") ([7163598][tax-info]). Google's US withholding page says a W-8BEN is
"required from individuals" outside the US, and that without a valid form Google "may apply backup
withholding at 24%" ([10349995][us-wht]). That page doesn't say how one-off app sales are classified,
so whether any US withholding applies with a W-8BEN in place is unconfirmed. The form is free to
submit in-console.

**Payouts.** Google starts payouts "each month on the 15th for the previous month's sales", moved to
the next business day at weekends and holidays; a wire then takes 5 to 7 business days, EFT 2 to 3
([7159355][payout]). The schedule can depend on the payment threshold set in the profile
([7159355][payout]).

## 2. VAT

**UK buyers.** "As the Merchant of Record for transactions with customers in the United Kingdom,
Google is responsible for determining, charging and remitting VAT" on paid apps bought through Play
billing, and "You don't need to calculate and send VAT separately" ([138000][vat]). Only purchases
through an alternative billing system make the developer the merchant of record ([138000][vat]).
This matches HMRC's general position that when digital services go through a platform, "the digital
platform may be responsible for accounting for VAT" ([GfC21][gfc21]), and the Developer Distribution
Agreement, section 3.4, which makes Google merchant of record in the countries it links to
([DDA][dda]).

**EU buyers.** Google charges and remits VAT on EU customers' Play billing purchases, and "Even if
you're not located in the EU, this VAT treatment still applies" ([138000][vat]). So a UK seller needs
no EU VAT registration (no OSS/non-Union scheme) for Play sales.

**Elsewhere.** The same page lists many more places where Google handles VAT or GST for sellers
outside the country, including Australia, Iceland, Liechtenstein, Norway, New Zealand, Japan, India
and most US states' sales tax ([138000][vat]). For a seller using only Play billing, there is
no country on that page where the seller has to register.

**Does a non-VAT-registered UK seller owe anything?** Not on the sales. Two edges:

- **Google's fee.** For UK-based developers, "local VAT will not apply to the service fee" but "you
  may need to self-assess VAT" ([138000][vat]), that is the reverse charge on a service bought from
  abroad. HMRC's manual says an unregistered business's reverse-charge services "must be added to
  their taxable turnover when considering the need to register" ([VATPOSS14700][revchg]). At 15% of
  sales this only matters near the threshold.
- **The threshold** is **£90,000** of taxable turnover over a rolling 12 months, or expected within
  the next 30 days ([when-to-register][vat-reg]). What the seller's own turnover is, when Google is the
  merchant of record, isn't spelt out (see Open questions); either way a £30 app would need about
  3,000 sales a year to approach it.

**How prices are entered.** The UK and every EU state are on Google's list of countries where the
price shown "must equal the amount paid at the time of payment", so it includes VAT
([138000][vat]). In other words a £29.99 UK price is what the buyer pays; Google takes the 20% UK VAT
out of it (£5.00), leaving £24.99 before Google's fee.

**Worked example (estimate, not from a source).** £29.99 UK price → £24.99 net of VAT → less 15%
(£3.75) → about **£21.24** to the developer. That assumes the fee is charged on the VAT-exclusive
price, which the fee pages don't state outright.

**A change to watch.** From 1 March 2027 Google Play moves to an "online marketplace model" in the
EEA and UK, and the developer's name replaces Google in the "Offered by" field ([17594752][trader]).
None of the pages read says whether Google stays merchant of record for VAT after that. Recheck the
VAT page ([138000][vat]) in early 2027.

## 3. Google's fee, and how to get 15%

**The current UK model.** For users in Australia, the EEA, Japan, the UK and the US, the fee depends
on whether a buyer's install is "new" or "existing", and the UK rollout date was **30 June 2026**
([112622][fees]). The fee table there and the fuller one in [16954621][lower-fees] give, for the
**initial purchase of a paid app**:

| Tier | New installs | Existing installs |
|---|---|---|
| First $1M (USD) annual earnings | 10% + billing fee | 10% + billing fee |
| Standard (above $1M) | 20% + billing fee | 25% + billing fee |
| Apps Experience / Games Level Up programmes | 15% + billing fee | 20% + billing fee |

The billing fee "is currently set at 5%" in the launched markets ([16954621][lower-fees]) and applies
to "the initial purchase of a paid app or game" ([112622][fees]). So a small seller pays **15% in
total** on UK, EEA and US sales. Google's announcement confirms the 10% starts "on your first $1M
(USD) in annual earnings" ([blog][blog-2026-06]). A new app has only new installs.

**Rest of the world** keeps the older model until the new fees roll out there on **30 September
2027** ([16954621][lower-fees]): 15% on the first $1M a year for developers **enrolled in the 15%
service fee tier**, otherwise the 30% standard rate ([112622][fees]).

**How to get 15%.** The 2021 tier needs enrolment: a payments profile, an account group with your
account as primary (declaring any associated accounts), and acceptance of the tier's terms, done on
the Associated developer accounts page ([10632485][tier]). The tier applies from the date enrolment
completes, not retrospectively ([10632485][tier]). Earnings are counted per calendar year
([10632485][tier]). The new-model pages don't say whether the UK/EEA/US 10% first-$1M rate needs that
enrolment ([16954621][lower-fees], [blog][blog-2026-06]). Enrolling costs nothing and covers both, so
do it before the app goes on sale.

The Apps Experience programme only lowers the rate above $1M ([16954621][lower-fees]); it's not
relevant here.

## 4. Trader status, and what becomes public

**The declaration.** "all active developer accounts must declare whether they are a trader or
non-trader under European Economic Area (EEA) and United Kingdom (UK) laws", by **1 February 2027**
for existing accounts and at creation for new ones ([17594752][trader]). Missing it can mean update
blocks and global removal ([17594752][trader]). It supports Play's move to an online marketplace model
in the EEA and UK from **1 March 2027** ([17594752][trader]). The UK equivalent of the EU rules is
covered by the same declaration; Google cites the UK DMCCA alongside the EU UCPD
([17594752][trader]).

**Are you a trader?** A trader acts "for purposes relating to their trade, business, craft or
profession" ([17594752][trader]). Google's first criterion, from the European Commission guidance, is
a profit-seeking motive, with "paid apps" as the example ([17594752][trader]). Selling a £30 app for
side income meets it. Declaring non-trader falsely is prohibited under the UCPD and DMCCA and "may
result in global removal" ([17594752][trader]). Google gives the non-trader route only to those who
don't distribute in the EEA or UK ([17594752][trader]).

**Can a non-trader sell a paid app?** Google's pages don't forbid it. A non-trader's EEA and UK buyers
are told that consumer protection rights "do not apply" ([17594752][trader]). But for this app the
question is moot: paid sales for profit make the owner a trader.

**What a trader must do.** Self-certify that the products comply with applicable law, and give a link
to each app's Terms of Service ([17594752][trader]). On a personal account, "you must provide a
contact phone number to be displayed on Google Play" and "your address will also be publicly
displayed" ([17594752][trader]).

**Exactly what becomes public (personal account, trader), from 1 March 2027:**

| Detail | Shown? | Source |
|---|---|---|
| Developer name (can be a trading name) | Yes, and replaces Google as "Offered by" in the EEA and UK | [13628312][req-info], [17594752][trader] |
| Legal name | Yes | [13628312][req-info] |
| Country | Yes | [13628312][req-info] |
| Developer email address | Yes (always) | [13628312][req-info] |
| Full postal address | Yes (already today for any account that monetises) | [13628312][req-info], [17594752][trader] |
| Phone number | Yes, for a trader on a personal account | [17594752][trader] |
| Terms of Service link | Yes, if provided | [17594752][trader] |
| Self-certification of compliance | Yes, to EEA and UK users | [17594752][trader] |

Google says users "everywhere" see the contact details, D-U-N-S number and ToS link, not only those
in the EEA and UK ([17594752][trader]). The address and phone are your real legal ones: the address
comes from the payments profile, which can't be a PO box ([13628312][req-info], [7161426][profile]).

**The only route to keep a home address and phone off the listing** is an organisation account
(Google then shows the organisation's name, D-U-N-S, address, email and phone
([13628312][req-info])), for example a limited company with a registered office address. That brings
company accounts and filings; whether Google accepts a virtual-office or formation-agent address is
not covered in the pages read.

**DSA.** The EU rule behind this is the Digital Services Act's trader traceability article (Article
30 of [Regulation (EU) 2022/2065][dsa]). Its text couldn't be fetched for this note; Google's pages
above are the operational version of it.

## 5. Income tax and National Insurance (tax year 2026 to 2027)

The current tax year runs 6 April 2026 to 5 April 2027 ([income-tax-rates][it-rates]). Figures below
are for that year.

**Is Play income trading income?** HMRC decides by the "badges of trade", including a profit-seeking
motive and the number of transactions; no single badge decides it, but "overall impression" does
([BIM20205][badges]). Building and selling a paid app repeatedly for profit points firmly to a trade
(this conclusion is mine, not HMRC's wording). So it's self-employment income, reported in Self
Assessment.

**Trading allowance.** "a tax exemption of up to £1,000 a year" of trading income
([allowances][allowance]). At or below £1,000 gross you generally needn't tell HMRC. Above it you must
register for Self Assessment, and can deduct either the £1,000 allowance or your actual expenses, not
both ([allowances][allowance]). "Gross income" is the total before any allowances or expenses
([allowances][allowance]). The allowance doesn't apply to income from your own or your spouse's
employer, a partnership, or a company you control ([allowances][allowance]).

At £21.24 a sale (the estimate above), about 48 sales a year pass £1,000 if gross means the payout;
about 41 if it means the price net of VAT but before Google's fee. See Open questions.

**Registering.** You must tell HMRC by **5 October** after the tax year in which you need a return
([register][sa-register], [allowances][allowance]). For income in 2026 to 2027, that's 5 October
2027. You then get a UTR ([register][sa-register]). For 2025 to 2026, returns and payment are due by
31 January 2027 online ([deadlines][sa-deadlines]); the same pattern gives 31 January 2028 for 2026 to
2027 (extrapolated).

**Also employed?** Nothing in the allowance rules bars an employee from using it, except for income
from their own employer ([allowances][allowance]). Profits are added to salary, so they're taxed at
your marginal rate: 20% basic up to £50,270, 40% higher up to £125,140, above a £12,570 personal
allowance ([income-tax-rates][it-rates]). An employee who files online by **30 December** can ask for
the tax to be collected through their PAYE tax code instead of a lump sum ([deadlines][sa-deadlines]).

**National Insurance.** Class 4 is 6% on profits between £12,570 and £50,270, and is due only if
self-employed **profits** exceed £12,570 ([NI rates][ni]). It's measured on profits from the trade,
not on salary, so a small side trade is unlikely to reach it. Class 2 is no longer payable; it's
voluntary below £7,105 of profits ([NI rates][ni]).

**Making Tax Digital** (quarterly digital records) applies from 6 April 2027 for qualifying income
over £30,000 in 2025 to 2026, and from 6 April 2028 for over £20,000 in 2026 to 2027
([MTD eligibility][mtd]). A £30 app would need roughly 700 to 1,000 sales a year to approach that.

## Open questions

- **Does the UK/EEA/US 10% first-$1M rate need enrolment in the 15% tier?** Not stated. Enrolling
  covers it either way.
- **Is the developer's turnover the customer price or Google's payout?** Google is merchant of record
  and the DDA calls it an "agent or marketplace service provider" ([DDA][dda]). Which figure counts as
  gross trading income (for the £1,000 test) and as taxable turnover (for the VAT threshold) is a
  question for an accountant.
- **After 1 March 2027,** does Google remain merchant of record for UK and EU VAT under the
  marketplace model? Recheck [138000][vat] then.
- **US withholding** on one-off app sales with a W-8BEN in place (UK–US treaty) isn't stated for Play
  app sales.
- **Organisation account to hide a home address:** whether a registered-office or virtual address is
  accepted, and the running cost of a company, weren't researched.

## Sources

- [acct-type]: https://support.google.com/googleplay/android-developer/answer/13634885 (Choose a developer account type)
- [req-info]: https://support.google.com/googleplay/android-developer/answer/13628312 (Required information to create a Play Console developer account)
- [profile]: https://support.google.com/googleplay/android-developer/answer/7161426 (Set up a payments profile)
- [tax-info]: https://support.google.com/googleplay/android-developer/answer/7163598 (Enter merchant tax information)
- [us-wht]: https://support.google.com/paymentscenter/answer/10349995 (US tax information reporting and withholding)
- [payout]: https://support.google.com/paymentscenter/answer/7159355 (Merchant payout schedule)
- [vat]: https://support.google.com/googleplay/android-developer/answer/138000 (Tax rates and VAT)
- [dda]: https://play.google/developer-distribution-agreement.html (Developer Distribution Agreement, effective 15 September 2025, sections 3.1 and 3.4)
- [fees]: https://support.google.com/googleplay/android-developer/answer/112622 (Service fees)
- [lower-fees]: https://support.google.com/googleplay/android-developer/answer/16954621 (Understanding Google Play's lower service fees)
- [tier]: https://support.google.com/googleplay/android-developer/answer/10632485 (Changes to Google Play's service fee in 2021: the 15% tier and enrolment)
- [blog-2026-06]: https://android-developers.googleblog.com/2026/06/play-expanded-billing.html
- [trader]: https://support.google.com/googleplay/android-developer/answer/17594752 (Trader status declaration)
- [dsa]: https://eur-lex.europa.eu/legal-content/EN/TXT/?uri=CELEX:32022R2065 (Digital Services Act; not fetched)
- [gfc21]: https://www.gov.uk/government/publications/help-with-vat-on-cryptoassets-gfc21/help-with-vat-treatment-of-cryptoassets-gfc21 (HMRC, "The place of supply of digital services")
- [revchg]: https://www.gov.uk/hmrc-internal-manuals/vat-place-of-supply-services/vatposs14700 (VATPOSS14700, reverse charge: registration)
- [vat-reg]: https://www.gov.uk/vat-registration/when-to-register
- [badges]: https://www.gov.uk/hmrc-internal-manuals/business-income-manual/bim20205 (BIM20205, badges of trade)
- [allowance]: https://www.gov.uk/guidance/tax-free-allowances-on-property-and-trading-income
- [sa-register]: https://www.gov.uk/register-for-self-assessment
- [sa-deadlines]: https://www.gov.uk/self-assessment-tax-returns/deadlines
- [it-rates]: https://www.gov.uk/income-tax-rates
- [ni]: https://www.gov.uk/self-employed-national-insurance-rates
- [mtd]: https://www.gov.uk/guidance/check-if-youre-eligible-for-making-tax-digital-for-income-tax

[acct-type]: https://support.google.com/googleplay/android-developer/answer/13634885
[req-info]: https://support.google.com/googleplay/android-developer/answer/13628312
[profile]: https://support.google.com/googleplay/android-developer/answer/7161426
[tax-info]: https://support.google.com/googleplay/android-developer/answer/7163598
[us-wht]: https://support.google.com/paymentscenter/answer/10349995
[payout]: https://support.google.com/paymentscenter/answer/7159355
[vat]: https://support.google.com/googleplay/android-developer/answer/138000
[dda]: https://play.google/developer-distribution-agreement.html
[fees]: https://support.google.com/googleplay/android-developer/answer/112622
[lower-fees]: https://support.google.com/googleplay/android-developer/answer/16954621
[tier]: https://support.google.com/googleplay/android-developer/answer/10632485
[blog-2026-06]: https://android-developers.googleblog.com/2026/06/play-expanded-billing.html
[trader]: https://support.google.com/googleplay/android-developer/answer/17594752
[dsa]: https://eur-lex.europa.eu/legal-content/EN/TXT/?uri=CELEX:32022R2065
[gfc21]: https://www.gov.uk/government/publications/help-with-vat-on-cryptoassets-gfc21/help-with-vat-treatment-of-cryptoassets-gfc21
[revchg]: https://www.gov.uk/hmrc-internal-manuals/vat-place-of-supply-services/vatposs14700
[vat-reg]: https://www.gov.uk/vat-registration/when-to-register
[badges]: https://www.gov.uk/hmrc-internal-manuals/business-income-manual/bim20205
[allowance]: https://www.gov.uk/guidance/tax-free-allowances-on-property-and-trading-income
[sa-register]: https://www.gov.uk/register-for-self-assessment
[sa-deadlines]: https://www.gov.uk/self-assessment-tax-returns/deadlines
[it-rates]: https://www.gov.uk/income-tax-rates
[ni]: https://www.gov.uk/self-employed-national-insurance-rates
[mtd]: https://www.gov.uk/guidance/check-if-youre-eligible-for-making-tax-digital-for-income-tax
