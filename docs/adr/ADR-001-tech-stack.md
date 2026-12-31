# ADR-001: Local integration baseline and remaining release gates

Updated 2026-12-25 (Asia/Shanghai). Decision: upgraded backend to **Spring Boot 4.1.4 + MyBatis Starter 4.1.0** (`Spring Framework 7.0.12`, `Tomcat 11.0.30`, `Jackson 3.1.9`, `Spring Security 7.1.4`, `Flyway 12.4.0`, `H2 2.4.240`); retired the former Spring VEX exemptions so Trivy SBOM and packaged JAR gates run fail-closed. Production release approval remains pending.

2026-11-01 security patch update: retain the above framework baseline, align Jackson through BOM2.21.7 and all embedded Tomcat artifacts to10.1.61. Backend verification now covers102 tests, including the application-specific Spring MVC exposure guard. See [current dependency review](../release/licenses/REVIEW.md) and [Spring VEX assessment](../security/spring-mvc-vex-review.md). This does not close production acceptance gates.

2026-12-25 major upgrade addendum: upgraded backend on branch `codex/upgrade-spring-boot-4` to **Spring Boot 4.1.4** + **MyBatis Starter 4.1.0** (`Spring Framework 7.0.12`, `Tomcat 11.0.30`, `Jackson 3.1.9`, `Spring Security 7.1.4`, `Flyway 12.4.0`, `H2 2.4.240`). Migrated `Jsons` and tests from Jackson 2 (`com.fasterxml.jackson.*`) to Jackson 3 (`tools.jackson.*`), adopted modular Boot 4 starters (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`, `spring-boot-starter-webmvc-test`, `spring-boot-starter-security-test`), updated Boot 4 auto-configuration/endpoint/test package names, passed all 159 backend tests, and retired `docs/security/spring-mvc.openvex.json` so Trivy SBOM and JAR gates run fail-closed with zero VEX.

| Component | Tested local version | Evidence and limit |
|---|---|---|
| Java | Amazon Corretto21.0.13+10-LTS | Actual compiler/tests/package. Local official archive ZIP CRC checked; vendor detached signature was not independently verified. |
| Maven |3.9.12|Actual offline repeat runs using dependencies previously resolved from Maven Central.|
| Backend |Spring Boot 4.1.4, MyBatis Starter 4.1.0|Upgraded on 2026-12-25; full backend verification passed with Spring Framework 7.0.12 / Tomcat 11.0.30 / Jackson 3.1.9.|
| Flyway |12.4.0|H2 V1-V12 migrations and tests; live MySQL8.4 V1-V11 synced.|
| PDF |Apache PDFBox3.0.8|Pinned after official release check;6focused export tests passed; PDF CJK requires an operator-supplied licensed TTF.|
| MySQL |8.4.13|Official ZIP MD5 matched; fresh isolated instance migrated V1-V5 and13HTTP checks passed on2026-10-24. Later V6+ migrations still require MySQL verification.|
| Node/npm |24.22.1 /11.19.1|Official Node ZIP SHA256 verified; frontend checks previously passed. Clean npm ci on2026-10-25 failed on Windows EPERM; integrity-checked cache extraction recovered245applicable packages, not a ci pass.|
| UI |Vue3.5.44, TS5.9.3, Pinia3.0.3, Element Plus2.14.7, Vite7.3.7|Exact direct/transitive pins and integrities are in frontend/package-lock.json.|

The second candidate Boot4.1.2 + Starter4.0.0 was attempted against an isolated copy of the application. Compilation failed because of the Jackson2 ObjectMapper/TypeReference imports and the changed Boot servlet-security auto-configuration package. This is application migration work, not an assertion that Boot4 is incompatible with Java21. Selecting3.5 avoids rewriting those integrations in this branch. The cached Boot3.3 offline profile was removed from the final POM; `verify.ps1 -Offline` changes only network usage, never versions.

On2026-10-24 the selected3.5 candidate passed actual Session/CSRF/Mapper/domain tests, and a MySQL8.4 instance passed the13named HTTP smoke scenarios. A browser fixture passed35route/viewport checks; it uses synthetic responses and is separate from live backend proof. The2026-10-25 environment blocks localhost sockets, so later live-network reruns are explicitly unverified.

Before production freeze: clean Maven/npm CI, complete dependency advisory/license/SBOM review (the npm bulk advisory check returned zero known advisories on2026-10-24, not a perpetual guarantee); final MySQL migrations/concurrency/EXPLAIN; HTTPS and real device browser authentication/download; Linux service, backup/PITR, load and recovery drills; reviewed exact runtime/OS/artifact digests. The build has no production sign-off.

Official references checked2026-10-24:

- https://docs.spring.io/spring-boot/3.5/system-requirements.html
- https://docs.spring.io/spring-boot/system-requirements.html
- https://mybatis.org/spring-boot-starter/mybatis-spring-boot-autoconfigure/
- https://nodejs.org/en/blog/release/v24.22.1
- https://dev.mysql.com/doc/refman/8.4/en/mysql-releases.html
- https://pdfbox.apache.org/download.html (3.0.8)
