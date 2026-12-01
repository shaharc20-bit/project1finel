def check(String name, String cmd) {
    if (params.MOCK_CHECKS) {
        echo "MOCK: ${name}"
    } else {
        sh cmd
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
        DEPARTMENT = 'devops'
        APP_NAME = 'flask-aws-monitor'
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
                script {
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
                            check('helm lint', '$RUN -w $WORKSPACE alpine/helm:3.16.2 lint chart')
                        }
                    }
                }
                stage('Security: bandit (Python)') {
                    steps {
                        script {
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

        stage('Build and scan image') {
            steps {
                sh 'docker build --pull -t $IMAGE:$TAG app'
                script {
                    check('trivy image report (HIGH,CRITICAL)', 'docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v trivy-cache:/root/.cache aquasec/trivy:latest image --severity HIGH,CRITICAL --ignore-unfixed --exit-code 0 $IMAGE:$TAG')
                    check('trivy image gate (CRITICAL, exit-code 1)', 'docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v trivy-cache:/root/.cache aquasec/trivy:latest image --severity CRITICAL --ignore-unfixed --exit-code 1 $IMAGE:$TAG')
                }
            }

        }
        stage('API tests (Postman)') {
            steps {
                script {
                    check('postman newman', '''
                        docker network create api-test-net
                        docker run -d --name api-test --network api-test-net $IMAGE:$TAG
                        for i in $(seq 1 20); do
                            docker run --rm --network api-test-net curlimages/curl -sf http://api-test:5001/health && break
                            sleep 2
                        done
                        docker run --rm --network api-test-net --volumes-from jenkins -w $WORKSPACE postman/newman run tests/postman/flask-aws-monitor.postman_collection.json --env-var base_url=http://api-test:5001
                    ''')
                }
            }
            post {
                always {
                    sh 'docker rm -f api-test || true; docker network rm api-test-net || true'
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
                sh '''
                    helm lint chart
                    helm template $APP_NAME ./chart -f chart/values-dev.yaml --set image.tag=$TAG | sed '/^# Source:/d' > $APP_NAME.yaml
                    cat $APP_NAME.yaml
                '''
            }
        }

        stage('Push to GitOps repo') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'github', usernameVariable: 'GIT_USER', passwordVariable: 'GIT_TOKEN')]) {
                    sh '''
                        { echo '#!/bin/sh'; echo 'case "$1" in Username*) echo "$GIT_USER" ;; *) echo "$GIT_TOKEN" ;; esac'; } > "$WORKSPACE/git-askpass.sh"
                        chmod 700 "$WORKSPACE/git-askpass.sh"
                        export GIT_ASKPASS="$WORKSPACE/git-askpass.sh" GIT_TERMINAL_PROMPT=0

                        rm -rf deploy-repo
                        git clone "https://$GITOPS_REPO" deploy-repo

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
            sh 'rm -rf deploy-repo git-askpass.sh'
        }
    }
}
