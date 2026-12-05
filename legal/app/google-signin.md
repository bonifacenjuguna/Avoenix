---
title: Google Sign-In
summary: What happens when you sign in with Google.
group: Third parties
order: 2
version: 1.1
updated: 2026-12-04
---
# Google Sign-In

Signing in with Google is optional. It uses Android's Credential Manager and Google Play services.

## What happens

1. Your phone asks Google to sign you in with a Google account on the phone.
2. Google returns a signed ID token.
3. Avoenix checks the token **on your phone** against Google's published signing keys, the issuer, the audience, the expiry and a fresh random nonce.
4. Avoenix keeps your stable Google user ID and the time you linked it on your phone, then discards the token.
5. Avoenix sends the token once to the Avoenix server, which checks it with Google to confirm it is genuine, and then records your Google ID, name and email. The token itself is not stored. See [Account and sign-in data](/account-data).

## What Avoenix does not do

It does not read your emails, contacts, Drive, calendar or any other Google data. It does not store your Google photo. It does not ask Google for extra access beyond your name and email address.

## Google's role

Google processes the sign-in under its own Privacy Policy and Terms. Google may show you its own consent screen. To remove the connection from Google's side, revoke Avoenix in your Google Account security settings.

## Your choices

You can unlink Google in Settings, then Account, as long as another sign-in method remains. See [Account and sign-in data](/account-data).
