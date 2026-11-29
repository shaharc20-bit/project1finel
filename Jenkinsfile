// Pipeline: checkout -> PARALLEL lint + security scan -> docker build -> trivy gate -> push to Docker Hub
//           -> helm template -> push the rendered manifest to the GitOps repo (project1-gitops); Argo CD deploys from there.
// MOCK_CHECKS=true prints "MOCK: ..." instead of running the lint/scan tools (allowed by the exam).
// The tools run in throw-away containers; --volumes-from jenkins gives them the Jenkins workspace
// (Jenkins runs in the container named "jenkins" and uses the host docker socket).
// Slack (optional, no plugin needed): set the environment variable SLACK_WEBHOOK_URL in Jenkins
// (Manage Jenkins -> System -> Global properties -> Environment variables). Not set = no message.

def check(String name, String cmd) {
    if (params.MOCK_CHECKS) {
        echo "MOCK: ${name}"
    } else {
        sh cmd
    }
}

// Slack message with curl (the Slack plugin is not installed). It never fails the build.
def notifySlack(String status) {
    if (!env.SLACK_WEBHOOK_URL) {
        echo 'Slack: SLACK_WEBHOOK_URL is not set, no message sent'
        return
    }
    withEnv(["SLACK_TEXT=${status}: ${env.JOB_NAME} #${env.BUILD_NUMBER} (image tag ${env.TAG ?: 'n/a'}) ${env.BUILD_URL}"]) {
        sh '''curl -sS -X POST -H 'Content-type: application/json' --data "{\\"text\\": \\"$SLACK_TEXT\\"}" "$SLACK_WEBHOOK_URL" || echo "Slack message failed"'''
    }
}

pipeline {
    agent any

    parameters {
        booleanParam(name: 'MOCK_CHECKS', defaultValue: false, description: 'Mock the lint and security tools (print instead of run)')
    }

    environment {
        RUN = 'docker run --rm --volumes-from jenkins'
        IMAGE = 'shaharc20/flask-aws-monitor'
        GITOPS_REPO = 'github.com/shaharc20-bit/project1-gitops.git'
        // The rendered manifest is written to systems/<DEPARTMENT>/<env>/<APP_NAME>.yaml in the GitOps repo
        DEPARTMENT = 'devops'
        APP_NAME = 'flask-aws-monitor'
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
                script {
                    // Image tag = short commit id of this (code) repo
                    env.TAG = sh(returnStdout: true, script: 'git rev-parse --short HEAD').trim()
                }
                echo "Image tag: ${env.TAG}"
            }
        }

        stage('Parallel Checks') {
            parallel {
                stage('Lint: flake8 (Python)') {
                    steps {
                        script {
                            check('flake8 app', '$RUN -w $WORKSPACE/app python:3.12-slim sh -c "pip install -q --no-cache-dir flake8 && flake8 ."')
                        }
                    }
                }
                stage('Lint: hadolint (Dockerfile)') {
                    steps {
                        script {
                            check('hadolint app/Dockerfile', 'docker run --rm -i hadolint/hadolint < app/Dockerfile')
                        }
                    }
                }
                stage('Lint: shellcheck (Shell)') {
                    steps {
                        script {
                            check('shellcheck *.sh', '''
                                files=$(find . -name "*.sh" -not -path "./.git/*")
                                if [ -n "$files" ]; then
                                    $RUN -w $WORKSPACE koalaman/shellcheck:stable $files
                                else
                                    echo "No shell scripts to check"
                                fi
                            ''')
                        }
                    }
                }
                stage('Lint: helm') {
                    steps {
                        script {
                            check('helm lint', '$RUN -w $WORKSPACE alpine/helm:3.16.2 lint helm/flask-app')
                        }
                    }
                }
                stage('Security: bandit (Python)') {
                    steps {
                        script {
                            // B104 = bind to 0.0.0.0, which is required inside a container
                            check('bandit app', '$RUN -w $WORKSPACE/app python:3.12-slim sh -c "pip install -q --no-cache-dir bandit && bandit -r . -x ./tests -ll -s B104"')
                        }
                    }
                }
                stage('Security: trivy fs (deps, secrets, config)') {
                    steps {
                        script {
                            check('trivy fs', '$RUN -v trivy-cache:/root/.cache aquasec/trivy:latest fs --scanners vuln,secret,misconfig --severity HIGH,CRITICAL --exit-code 0 $WORKSPACE')
                        }
                    }
                }
                stage('Unit tests (pytest + moto)') {
                    steps {
                        script {
                            check('pytest app/tests', '$RUN -e PYTHONDONTWRITEBYTECODE=1 -w $WORKSPACE/app python:3.12-slim sh -c "pip install -q --no-cache-dir -r requirements-dev.txt && python -m pytest -q -p no:cacheprovider tests"')
                        }
                    }
                }
            }
        }

        stage('Build image') {
            steps {
                sh 'docker build -t $IMAGE:$TAG app'
            }
        }

        stage('Scan image (trivy)') {
            steps {
                script {
                    // 1. report: every HIGH and CRITICAL finding is printed (does not fail the build)
                    check('trivy image report (HIGH,CRITICAL)', 'docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v trivy-cache:/root/.cache aquasec/trivy:latest image --severity HIGH,CRITICAL --ignore-unfixed --exit-code 0 $IMAGE:$TAG')
                    // 2. gate: a CRITICAL vulnerability that has a fix FAILS the build (exit code 1), the image is not pushed
                    check('trivy image gate (CRITICAL, exit-code 1)', 'docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v trivy-cache:/root/.cache aquasec/trivy:latest image --severity CRITICAL --ignore-unfixed --exit-code 1 $IMAGE:$TAG')
                }
            }
        }

        stage('Push to Docker Hub') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'dockerhub', usernameVariable: 'DH_USER', passwordVariable: 'DH_TOKEN')]) {
                    sh '''
                        echo "$DH_TOKEN" | docker login -u "$DH_USER" --password-stdin
                        docker push $IMAGE:$TAG
                    '''
                }
            }
        }

        stage('Helm template') {
            steps {
                // helm template renders the chart with the dev values and the new image tag into one yaml file
                sh '''
                    helm lint helm/flask-app
                    helm template flask-app helm/flask-app -f helm/flask-app/values-dev.yaml --set image.tag=$TAG > $APP_NAME.yaml
                    cat $APP_NAME.yaml
                '''
            }
        }

        stage('Push to GitOps repo') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'github', usernameVariable: 'GIT_USER', passwordVariable: 'GIT_TOKEN')]) {
                    sh '''
                        rm -rf deploy-repo
                        git clone "https://$GIT_USER:$GIT_TOKEN@$GITOPS_REPO" deploy-repo

                        # The dev environment follows every build. qa and prd are promoted by hand (pull request).
                        mkdir -p deploy-repo/systems/$DEPARTMENT/dev
                        cp $APP_NAME.yaml deploy-repo/systems/$DEPARTMENT/dev/$APP_NAME.yaml

                        cd deploy-repo
                        git config user.name "jenkins"
                        git config user.email "jenkins@aws-lab"
                        git add -A
                        if git diff --cached --quiet; then
                            echo "GitOps repo already has $IMAGE:$TAG"
                            exit 0
                        fi
                        git commit -m "Deploy $IMAGE:$TAG"

                        # up to 3 push attempts; the flag makes the stage FAIL when every attempt was rejected
                        pushed=false
                        for attempt in 1 2 3; do
                            if git push origin HEAD:main; then
                                pushed=true
                                break
                            fi
                            echo "push rejected (attempt $attempt), rebasing"
                            git pull --rebase origin main
                        done
                        if [ "$pushed" != "true" ]; then
                            echo "ERROR: push to the GitOps repo failed after 3 attempts"
                            exit 1
                        fi
                    '''
                }
            }
        }
    }

    post {
        always {
            sh 'docker logout || true'
            sh 'rm -rf deploy-repo'
        }
        success {
            script { notifySlack('SUCCESS') }
        }
        failure {
            script { notifySlack('FAILED') }
        }
    }
}
