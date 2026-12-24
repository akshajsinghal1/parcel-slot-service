#!/usr/bin/env bash
# Runs the Jenkinsfile in the Jenkins from compose.yaml, following the README: start Jenkins, finish the setup
# wizard, create a Pipeline job from SCM and build it. Everything goes through Jenkins' own HTTP API.
#
#   scripts/test-jenkins.sh start                 start Jenkins and create the job
#   scripts/test-jenkins.sh build                 build with the default parameters
#   scripts/test-jenkins.sh build DEPLOY=true     build and deploy to Kubernetes
#   scripts/test-jenkins.sh kubeconfig FILE       add the kubeconfig credential that deploying needs
set -euo pipefail

URL=http://localhost:8081
JOB=parcel-slot-service
OUT=${OUT:-jenkins-results}
mkdir -p "$OUT"
session=$(mktemp)
trap 'rm -f "$session"' EXIT

jenkins() { docker compose --profile ci exec -T jenkins "$@"; }

login() {
  password=$(jenkins cat /var/jenkins_home/secrets/initialAdminPassword | tr -d '\r\n')
  crumb=$(call "$URL/crumbIssuer/api/json" | jq -r '"\(.crumbRequestField): \(.crumb)"')
}
call() { curl -sS --fail-with-body -u "admin:$password" -b "$session" -c "$session" "$@"; }
post() { call -X POST -H "$crumb" "$@"; }
groovy() { post --data-urlencode "script=$1" "$URL/scriptText"; }

start() {
  docker compose --profile ci up -d --build jenkins
  for _ in $(seq 100); do
    [ "$(curl -s -o /dev/null -w '%{http_code}' "$URL/login")" = 200 ] && break
    sleep 3
  done
  login
  groovy '
    println "Jenkins ${jenkins.model.Jenkins.VERSION}, setup state ${jenkins.model.Jenkins.get().installState.name()}"
    jenkins.model.Jenkins.get().setInstallState(jenkins.install.InstallState.INITIAL_SETUP_COMPLETED)
    new ArrayList(jenkins.model.Jenkins.get().pluginManager.plugins).sort { it.shortName }.each { println "${it.shortName} ${it.version} ${it.active ? "" : "NOT ACTIVE"}" }
    jenkins.model.Jenkins.get().pluginManager.failedPlugins.each { println "FAILED ${it.name}: ${it.cause}" }' | tee "$OUT/plugins.txt"
  post -H 'Content-Type: application/xml' "$URL/createItem?name=$JOB" --data-binary @- <<XML
<flow-definition>
  <definition class="org.jenkinsci.plugins.workflow.cps.CpsScmFlowDefinition">
    <scm class="hudson.plugins.git.GitSCM">
      <configVersion>2</configVersion>
      <userRemoteConfigs>
        <hudson.plugins.git.UserRemoteConfig><url>file:///workspace/parcel-slot-service</url></hudson.plugins.git.UserRemoteConfig>
      </userRemoteConfigs>
      <branches><hudson.plugins.git.BranchSpec><name>*/main</name></hudson.plugins.git.BranchSpec></branches>
    </scm>
    <scriptPath>Jenkinsfile</scriptPath>
    <lightweight>true</lightweight>
  </definition>
</flow-definition>
XML
  echo "Job $JOB created"
}

build() {
  login
  local number state result
  number=$(call "$URL/job/$JOB/api/json" | jq .nextBuildNumber)
  if [ $# -gt 0 ]; then post "$URL/job/$JOB/buildWithParameters?$1"; else post "$URL/job/$JOB/build"; fi
  echo "Build $number started ${1:-}"
  for _ in $(seq 400); do
    state=$(call "$URL/job/$JOB/$number/api/json" 2>/dev/null) && [ "$(jq -r .building <<< "$state")" = false ] && break
    sleep 3
  done
  result=$(jq -r .result <<< "$state")
  call "$URL/job/$JOB/$number/consoleText" > "$OUT/build-$number.txt"
  call "$URL/job/$JOB/$number/wfapi/describe" > "$OUT/build-$number.json" || true
  call "$URL/job/$JOB/$number/testReport/api/json?tree=passCount,failCount,skipCount" > "$OUT/build-$number-tests.json" || true
  jq -r '.stages[] | "\(.status)  \(.name)  \(.durationMillis / 1000 | floor) s"' "$OUT/build-$number.json" || true
  jq -c 'del(._class)' "$OUT/build-$number-tests.json" || true
  echo "Build $number: $result"
  [ "$result" = SUCCESS ] || { tail -60 "$OUT/build-$number.txt"; exit 1; }
}

kubeconfig() {
  login
  docker compose --profile ci cp "$1" jenkins:/tmp/kubeconfig
  groovy '
    import com.cloudbees.plugins.credentials.*
    def file = new File("/tmp/kubeconfig")
    def credential = new org.jenkinsci.plugins.plaincredentials.impl.FileCredentialsImpl(
        CredentialsScope.GLOBAL, "kubeconfig", "Test cluster", "config", SecretBytes.fromBytes(file.bytes))
    SystemCredentialsProvider.getInstance().getStore().addCredentials(com.cloudbees.plugins.credentials.domains.Domain.global(), credential)
    file.delete()
    println "Added the kubeconfig credential"'
}

"$@"
