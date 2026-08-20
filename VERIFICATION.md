# Verification status

Being precise about what has been executed versus reviewed, so nothing is
overstated.

## Fully executed and verified

The `core/` and `protocol/` packages are **unchanged** from the earlier
version of this project:

- checked byte-for-byte against a reference implementation (GF ops, generator
  matrix, fragment bytes, SHA-256 cross-checksums, homomorphic fingerprints,
  FPCC digest, per-fragment verification, and decode), and
- run in a live 5-node cluster end-to-end, including a lying-server test (a
  node corrupts its fragment but keeps serving) and a simultaneous dead-node
  test, both of which reconstructed correctly.

The `src/test/java` unit tests re-check these core properties and run under
`mvn test`.

## Compiled, not yet run in this environment

The Spring Boot transport layer (`web/NodeController`, `PeerBroadcaster`,
`VerdictFsConfig`, `VerdictFsApplication`, the DTOs, `client/VerdictFsClient`,
`client/Cli`) was type-checked against the Spring/Jackson API surface - every
file compiles cleanly against those signatures, which rules out wrong
annotations, bad method signatures, broken imports, and type mismatches.

It has **not** been booted end-to-end here, because this build sandbox cannot
reach Maven Central to download the Spring Boot dependencies. The final
`mvn clean package && ./run_local.sh start` step runs on your machine, where
the dependencies resolve normally.

Note on the `RestClient`/`JdkClientHttpRequestFactory` API used for HTTP
calls: this is part of Spring Framework 6.1, which ships with the Spring Boot
3.2.5 parent already pinned in `pom.xml`, so no version bump is needed - but
it's worth double-checking `factory.setReadTimeout(...)` resolves against
that exact Spring Framework version on your machine, since request-factory
APIs are one of the areas that shifted between recent Spring Boot releases.

## Maven Wrapper provenance

`mvnw`, `mvnw.cmd`, and `.mvn/wrapper/maven-wrapper.properties` were pulled
from the official `apache/maven-wrapper` GitHub repository, tag
`maven-wrapper-3.3.4` (the `only-script` distribution type - self-contained
scripts, no binary jar committed to the repo). Two edits were made on top of
the unmodified upstream scripts:

1. Filled in the `@@project.version@@` placeholder in a comment line with
   `3.3.4` - cosmetic only, no logic changed.
2. Added a small auto-correction block near the top of both `mvnw` and
   `mvnw.cmd`: if `JAVA_HOME` points at the JDK's own `bin` directory (e.g.
   `C:\Java\jdk-17\bin`) instead of the JDK root that contains it (e.g.
   `C:\Java\jdk-17`) - a common mistake, since some JDK installers or manual
   setups get this wrong - the script strips the trailing `bin` before
   handing off to the real Maven distribution it downloads. Without this,
   the downloaded Maven's own launcher script fails with "The JAVA_HOME
   environment variable is not defined correctly" even though `mvnw` itself
   downloaded and unpacked Maven successfully.

`maven-wrapper.properties` pins `distributionUrl` to Apache Maven 3.9.9 from
`repo.maven.apache.org`, which the wrapper script downloads the first time
you run `mvnw`/`mvnw.cmd` - this requires your machine to have normal
internet access, which it will, since this repository build sandbox is the
only thing with restricted network access, not your machine.

## What to run on your machine to confirm

```bash
./mvnw clean package       # (or mvn, if you have it installed) resolves deps, compiles, builds the jar
./mvnw test                 # core unit tests
./run_local.sh start       # boot the 5-node cluster
./run_local.sh put ./README.md demo
./run_local.sh get demo /tmp/demo.out
./run_local.sh lie 0 demo
./run_local.sh get demo /tmp/demo2.out   # node0 shows FAIL-lying, still reconstructs
./run_local.sh stop
```

If anything doesn't line up when you run it, it will be in the Spring wiring
(the compiled-but-not-booted layer), not the protocol - say the word and I'll
fix it.
