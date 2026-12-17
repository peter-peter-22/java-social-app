# Risks, limitations and flaws of the media service

Check here first when something goes wrong: this is the known-vulnerability log. Binding rules
live in `AGENTS.md`; this document records accepted flaws and deferred revisions, not plans to
execute.

## Upload versioning in the authentication
The version in the upload read URLs refers to the asset version of the upload/variant
that is derived from the creation date of the asset to ensure one immutable cache per read URL.

The download authentication is issued to upload key + upload id + version.
This is over-complicated, and it requires separate download tokens per variants.
Keeping the upload id (+expiration and key id) alone in the download token should be sufficient.
Here is why:
- The authentication is in the media-api that can see the upload id.
- The upload visibility is decided per upload id. 
- The upload permissions are immutable, only a new upload with the same key could get a new visibility.
- The upload ID changes when the upload with a key is replaced. (Unless there is a UUID collision that is rare.)

Therefore, one upload ID is one unique group of assets with immutable visibility.
New or replaced variants have the same visibility as the upload id.

Revision is deferred until the final CDN architecture is visible or until this behavior is complicating the development.

## Region-local upload-permission use counters
The upload-permission use budget (maximum three uses) is a regional Hazelcast map with entries that
expire with the signature. A full regional memory loss or a token used in another region can allow
up to the budget again; this is accepted as an insignificant abuse threat. The counter is not
replicated across regions. Async upload outcomes are delivered to the social API through an
optional webhook; delivery is retried but not guaranteed, so a rare social receipt can remain
ISSUED or READY until future cleanup. Cleanup of READY-unconfirmed and ISSUED-with-lost-webhook
receipts is deferred.
