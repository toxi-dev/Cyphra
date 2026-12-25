# Live web protection

Cyphra blocks known phishing domains and their subdomains using the device-local CERT Polska Warning List. Source: https://cert.pl/en/warning-list/ and https://hole.cert.pl/domains/v2/domains.txt. No affiliation or endorsement. The public suffix list (MPL-2.0) is from https://publicsuffix.org/list/public_suffix_list.dat.

Manual refresh downloads only the fixed official HTTPS list, validates the whole candidate, then replaces the prior list. Failed refreshes retain the last good data. No visited URLs are sent to the provider and no TLS interception occurs. Lists can miss threats or contain false positives; protection does not guarantee safety. The built-in ad blocker and Gecko protections remain enabled independently.
