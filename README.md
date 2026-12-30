### FileCoreLibrary

Please see the entry point repo: https://github.com/archos-sa/aos-AVP

This git repo is part of NOVA opeN sOurce Video plAyer, a video player software for Android. Please see the entry point repo: https://github.com/nova-video-player/aos-AVP

This library provides smb, sftp, document provider, external storage access for file browsing support. 

NOVA is a fork of the open source project Archos Video Player Community Edition available here https://github.c om/archos-sa/aos-AVP

### Testing local jcifs changes

Build the library from the workspace root with JDK 17:

```sh
mvn -f ext/jcifs/pom.xml \
  -Dtest=SmbAdaptiveReadTest,SmbTransportMultiCreditTest,Smb2MultiCreditTest,SmbTransportFramingTest \
  -Dformatter.skip=true package
```

Then pass the built JAR to your usual Android build, using an absolute path:

```sh
cd Video
./gradlew -PjcifsJar=/absolute/path/to/ext/jcifs/target/jcifs-3.0.7-SNAPSHOT.jar assembleNoamazonDebug
```

By default Gradle uses `com.github.courville:jcifs:v3.0.7-nova2`. The override
keeps SLF4J and Bouncy Castle on the classpath. The old `jcifsNgJar` property
is accepted as an alias, but the JAR must use the new `org.codelibs.jcifs.smb` API.

The patched library keeps 1 MiB playback reads when 16 credits are available,
reduces regular-file reads to the current credit window, and waits for one credit
when none are available. Device testing should cover large files, seeking,
repeated start/stop, and concurrent metadata access on the affected SMB servers.
