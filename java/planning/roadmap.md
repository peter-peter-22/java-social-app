# User roadmap

This roadmap is a high level overview of the planned features or topics.
The execution of the steps is not ordered, the order is depending on which one is the easiest to implement at the given state.
If you are an AI, do not pick up new objectives from here those aren't a part of the prompt/plan.

# Baseline application

- [ ] Add raw uploads.

- [ ] Test multi region object storage behavior in reproducible integration test.

- [ ] Build a minimal functioning post creation web API.

- [ ] Build a minimal client, enough to test the full post and file upload.

- [ ] Implement live streams.

- [ ] Plan the complete project shape and conventions (API gateway setup, openAPI, user authentication, conventions, observability) after the media service is and a baseline post service is ready.

- [ ] Investigate how a realistic modern microservice application works. (How the internal communication works. Edge or cluster deployment? How security and authentication is done?)

- [ ] Revise the water-falling database queries and transformations in the media service. Deferred until it is decided how the caching will affect this.

- [ ] Revise the code when all functions except the live steams of the media cloud are ready. (The live streams would depend on faulty logic otherwise.)
  - Risky parts: 
    - arch unit tests
    - download authentication (Phase 1 done: per-file query tokens bound to
      the upload id + file asset version; no header auth, no revocation)
    - upload authentication
    - CDN behavior: the nginx edge is legacy, frozen in
      `modules/media/deployment/legacy-nginx/`, and removed from the compose
      stack and the tests. Do not revive it; a future CDN choice overwrites it.
  - Known issues:
    - [x] the content type of the asset registry is served for all objects. the content type should be recorded in the object storage and served from there.
    - extend and validate the HLS documentation after further tests were made. (deferred until the live streams work)
- The CDN caching and other details are deferred until a test build can be deployed on a real server provider and the CDN service is chosen. The nginx edge stays legacy (frozen, untested) until then. The download tokens already carry everything a future edge needs: a versioned path per file plus a stateless `e,s,k` signature bound to the upload id.

# Verify the behavior of the used services

Some behavior for the used services is assumed and need to be tested.
- [ ] Check how the Minio replication works between regions. 
- [ ] Check if the Minio object life-cycle policies are actually applied to multipart uploads and existing temporal objects.
- [ ] Check how the CockroachDB replication works between regions.

These tests should be done with container tests those are not parts of the main application tests.
The tests are excepted to be slow, running them regularly along with the other tests must be avoided.
After confirming what happens, a test should be created that checks if the service still works as intended after a possible replacement or update.

# Seek improvements

Validate the seemingly pointless usage of transactions and flushing on some repositories.

Check the advantages of package scoped constructors. (probably useless)

Seek for improvements in the microservice architecture.
- gRPC? 
- [x] Arch unit 
- JDK 28 value classes?

# Explore real deployment and architectures

How the complete deployment will work?

Discover kubernetes, AWS, Azure, ect.

Complete the architecture example tutorials.

# Expand

Implement the rest of the application.
Excepted:
- Post feed with ranking and fanout.
- Direct messages.
- Gmail authentication.