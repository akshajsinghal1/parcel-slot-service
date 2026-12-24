# Jenkins with the Docker CLI and kubectl, for running this repo's Jenkinsfile locally.
FROM jenkins/jenkins:2.580.1-lts-jdk21

USER root
COPY --from=docker:cli /usr/local/bin/docker /usr/local/bin/docker
# Without buildx, "docker build" falls back to the old builder, which Docker is about to remove.
COPY --from=docker:cli /usr/local/libexec/docker/cli-plugins/docker-buildx /usr/local/libexec/docker/cli-plugins/docker-buildx
RUN curl -fsSL -o /usr/local/bin/kubectl \
        "https://dl.k8s.io/release/$(curl -fsSL https://dl.k8s.io/release/stable.txt)/bin/linux/amd64/kubectl" \
    && chmod +x /usr/local/bin/kubectl
# The mounted repository belongs to the host's user, and git only reads other users' repositories listed here.
RUN git config --system --add safe.directory /workspace/parcel-slot-service/.git

USER jenkins
RUN jenkins-plugin-cli --plugins \
        workflow-aggregator \
        git \
        docker-workflow \
        pipeline-stage-view \
        timestamper \
        junit \
        credentials-binding
