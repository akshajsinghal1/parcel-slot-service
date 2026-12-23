# Jenkins with the Docker CLI and kubectl, for running this repo's Jenkinsfile locally.
FROM jenkins/jenkins:2.580.1-lts-jdk21

USER root
COPY --from=docker:cli /usr/local/bin/docker /usr/local/bin/docker
RUN curl -fsSL -o /usr/local/bin/kubectl \
        "https://dl.k8s.io/release/$(curl -fsSL https://dl.k8s.io/release/stable.txt)/bin/linux/amd64/kubectl" \
    && chmod +x /usr/local/bin/kubectl

USER jenkins
RUN jenkins-plugin-cli --plugins \
        workflow-aggregator \
        git \
        docker-workflow \
        pipeline-stage-view \
        timestamper \
        junit \
        credentials-binding
