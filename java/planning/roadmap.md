# User roadmap

This roadmap is a high level overview of the planned features or topics.
The execution of the steps is not ordered, the order is depending on which one is the easiest to implement at the given state.
If you are an AI, do not pick up new objectives from here those aren't a part of the prompt/plan.

# Baseline application

- [x] Add raw uploads.

- [x] Test multi region object storage behavior in reproducible integration test.

- [x] Build a minimal functioning post creation web API.

- [x] Build a minimal client, enough to test the full post and file upload.

- [ ] Implement live streams.

- [ ] Plan the complete project shape and conventions (API gateway setup, openAPI, user authentication, conventions, observability) after the media service is and a baseline post service is ready.

- [ ] Investigate how a realistic modern microservice application works. (How the internal communication works. Edge or cluster deployment? How security and authentication is done?)

- [ ] Revise the water-falling database queries and transformations in the media service. Deferred until it is decided how the caching will affect this.

- [ ] Extend and validate the HLS documentation after further tests were made. (deferred until the live streams work)

- [ ] Reconsider the per type upload quota. It seems like needless complexity.

- The CDN caching and other details are deferred until a test build can be deployed on a real server provider and the CDN service is chosen. The nginx edge stays legacy (frozen, untested) until then. The download tokens already carry everything a future edge needs: a versioned path per file plus a stateless `e,s,k` signature bound to the upload id.

# Verify the behavior of the used services

Some behavior for the used services is assumed and need to be tested.
- [x] Check how the Minio replication works between regions.
- [x] Check if the Minio object life-cycle policies are actually applied to multipart uploads and existing temporal objects. -> Verdict: cannot be tested.
- [x] Check how the CockroachDB replication works between regions.

These tests should be done with container tests those are not parts of the main application tests.
The tests are excepted to be slow, running them regularly along with the other tests must be avoided.
After confirming what happens, a test should be created that checks if the service still works as intended after a possible replacement or update.

# Seek improvements

Validate the seemingly pointless usage of transactions and flushing on some repositories.

Check the advantages of package scoped constructors. (probably useless)

Seek for improvements in the microservice architecture.
- gRPC?
- JDK 28 value classes?

# Explore real deployment and architectures

How the complete deployment will work?

Discover kubernetes, AWS, Azure, ect.

Complete the architecture example tutorials.

The deferred production preparations (runtime hardening, TLS, credentials, backups, observability)
are listed in `production-preparations.md`.

# Expand

Implement the rest of the application.
Excepted:
- Post feed with ranking and fanout.
- Direct messages.
- Gmail authentication.
- Real email verification, whitelist email domains.