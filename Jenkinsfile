// Declarative pipeline for the local Jenkins in compose.yaml (profile "ci").
// Integration tests start containers through the host's Docker socket (Testcontainers).
pipeline {
    agent any

    options {
        timestamps()
        timeout(time: 45, unit: 'MINUTES')
        buildDiscarder(logRotator(numToKeepStr: '20'))
    }

    parameters {
        booleanParam(name: 'DEPLOY', defaultValue: false,
                description: 'Deploy to Kubernetes afterwards (needs a "kubeconfig" secret-file credential)')
    }

    environment {
        IMAGE = "parcel-slot-service:${env.BUILD_NUMBER}"
    }

    stages {
        stage('Build and unit tests') {
            steps {
                sh 'chmod +x mvnw && ./mvnw -B -ntp clean test'
            }
            post {
                always {
                    junit allowEmptyResults: true, testResults: 'target/surefire-reports/*.xml'
                }
            }
        }

        stage('Integration tests') {
            steps {
                sh './mvnw -B -ntp failsafe:integration-test failsafe:verify'
            }
            post {
                always {
                    junit allowEmptyResults: true, testResults: 'target/failsafe-reports/*.xml'
                }
            }
        }

        stage('Docker image') {
            steps {
                sh 'docker build -t "$IMAGE" -t parcel-slot-service:local .'
            }
        }

        stage('Deploy to Kubernetes') {
            when {
                expression { params.DEPLOY }
            }
            steps {
                withCredentials([file(credentialsId: 'kubeconfig', variable: 'KUBECONFIG')]) {
                    sh '''
                        kubectl apply -k k8s/overlays/local
                        kubectl -n parcel-slots set image deployment/parcel-slot-service app="$IMAGE"
                        kubectl -n parcel-slots rollout status deployment/parcel-slot-service --timeout=10m
                    '''
                }
            }
        }
    }
}
