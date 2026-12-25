#!/usr/bin/env bash
#
# Runs the benchmarks and saves the log, the results and the tables into runs/<YYYY_MM_DD>/
# (see RunBenchmarks).
#
# Usage: ./run.sh [-Q <Quadruple version>] [JMH options and benchmark names]
#   -Q  the version of Quadruple to test (1.7.1 and later are taken from Maven Central, the earlier ones
#       must be in the local Maven repository); by default, the version set in pom.xml.
#       The jar for it is built if it does not exist.
# On Windows, use run.cmd.
# Options for RunBenchmarks itself (system properties, see Cooling) go into JAVA_OPTS, e.g.
#   JAVA_OPTS="-Dcooling=off" ./run.sh ParseBench
# Examples:
#   ./run.sh                                       all the benchmarks
#   ./run.sh -prof gc ParseBench                   parsing only, with the allocation profiler
#   ./run.sh -Q 1.2.2-SNAPSHOT                     all the benchmarks with Quadruple 1.2.2-SNAPSHOT
#   ./run.sh LargeArrayBench -e Size16M -prof gc \
#            -prof com.mvohm.quadruple.quadruple_benchmark.CpuTimeProfiler

set -euo pipefail
cd "$(dirname "$0")"

version=$(sed -n 's:.*<quadruple.version>\(.*\)</quadruple.version>.*:\1:p' pom.xml | head -1)
if [[ "${1:-}" == "-Q" ]]; then
  version=$2
  shift 2
fi

jar="target/benchmarks-$version.jar"
if [[ ! -f "$jar" ]]; then
  echo "Building $jar"
  profile=()
  older_than() { [[ "$(printf '%s\n' "$1" "${version%%-*}" | sort -V | head -1)" != "$1" ]]; }
  # The versions before 1.4.0 don't have QuadValue, those before 1.6.0 don't have the whole QuadMath
  if older_than 1.4.0; then
    profile=(-P before-1.4)
  elif older_than 1.6.0; then
    profile=(-P before-1.6)
  fi
  if (( ${#profile[@]} )); then
    rm -rf target/classes target/generated-sources  # There may be classes that use QuadValue or QuadMath
  fi
  coords=()
  # Maven Central has the versions from 1.7.1, the earlier ones exist only under the old coordinates
  if older_than 1.7.1; then
    coords=(-Dquadruple.groupId=com.mvohm.quadruple -Dquadruple.artifactId=Quadruple)
  fi
  mvn -q package -Dquadruple.version="$version" "${profile[@]}" "${coords[@]}"
fi

exec java ${JAVA_OPTS:-} -cp "$jar" com.mvohm.quadruple.quadruple_benchmark.RunBenchmarks "$@"
