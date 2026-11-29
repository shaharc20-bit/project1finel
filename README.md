# project1finel - code repository

Flask AWS Monitor: the application, its Docker image, the CI pipelines and the Helm chart.
Jenkins builds the image and hands the result to the **GitOps repo**, and Argo CD deploys it to Kubernetes.

## The repositories

| Repository | Holds |
|---|---|
| **project1finel** (this one) | app, Dockerfile, Jenkinsfile, Azure pipeline, Helm chart, k8s manifests, shared library |
| [project1-gitops](https://github.com/shaharc20-bit/project1-gitops) | what Argo CD deploys: rendered manifests `systems/<department>/<env>/`, one ApplicationSet (Git files generator), bonus apps |
| [project1-terraform](https://github.com/shaharc20-bit/project1-terraform) | AWS infrastructure: VPC, EC2, Docker, k3s, Jenkins, Argo CD, and the exam "builder" |

## Structure

```
app/                    Flask AWS Monitor (app.py, fixed), Dockerfile, tests, docker-compose.yml  (+ prOne app: one.py)
helm/flask-app/         Helm chart: Deployment, Service, ConfigMap, optional Ingress, values-dev/qa/prd.yaml, AWS keys from aws-values.yaml (git-ignored)
Jenkinsfile             CI pipeline: parallel lint + security scan, build, trivy gate, push, helm template, push the manifest to the GitOps repo
azure-pipelines.yml     Azure DevOps pipeline with the same stages (bonus)
k8s/                    plain Kubernetes manifests (Section 7)
shared-library/         Jenkins shared library (vars/), optional
docs/evidence/          logs and screenshots that show every part working
```

Every folder has its own `README.md`: what is implemented, what is missing, how to run it.

## Flow

```
git push (merge to main)
  -> Jenkins: parallel lint + scan -> docker build -> trivy gate -> docker push -> helm template
  -> git push of systems/devops/dev/flask-aws-monitor.yaml to project1-gitops
  -> Argo CD (auto sync) -> k3s
```

## Pipeline (Jenkinsfile)

| Stage | What it does |
|---|---|
| Checkout | Image tag = short commit id of this repo |
| Parallel Checks | flake8, hadolint, shellcheck, helm lint, bandit, trivy fs, pytest - at the same time |
| Build image | `docker build -t shaharc20/flask-aws-monitor:<tag> app` |
| Scan image (trivy) | report of HIGH + CRITICAL (exit 0), then a **gate**: a CRITICAL finding with a fix fails the build (`--exit-code 1`) and nothing is pushed |
| Push to Docker Hub | `docker push` with the `dockerhub` credential |
| Helm template | `helm lint`, `helm template -f values-dev.yaml --set image.tag=<tag>` -> `flask-aws-monitor.yaml` |
| Push to GitOps repo | copies the manifest to `systems/devops/dev/flask-aws-monitor.yaml`, commits, pushes (3 attempts with a flag: the stage **fails** if every push is rejected) |
| post | `docker logout`; optional Slack message (below) |

`MOCK_CHECKS=true` prints `MOCK: ...` instead of running the lint and scan tools (the exam allows mocks).

**Slack (optional, no plugin):** set the environment variable `SLACK_WEBHOOK_URL` in Jenkins (Manage Jenkins -> System -> Global properties -> Environment variables). The pipeline then posts SUCCESS / FAILED with `curl`. Not set = no message and the build is not affected. Mock: not tested against a real Slack workspace.

The department name (`devops`) and the app name are the variables `DEPARTMENT` and `APP_NAME` at the top of the Jenkinsfile.

## App

The Docker image runs **`app/app.py`** - the exam application (EC2 instances, VPCs, Load Balancers, AMIs; port 5001; `/health`).
The earlier prOne app (`app/one.py`) is still in the folder; switch back by changing the last line of `app/Dockerfile` to `CMD ["python", "one.py"]`.

```
cd app
pip install -r requirements-dev.txt
python -m pytest -q tests          # mocked AWS (moto)
AWS_REGION=us-east-1 python app.py # http://localhost:5001  (AWS keys from the environment)
```

## Security

- AWS keys and tokens are never in git: environment variables, `aws-values.yaml` (git-ignored), Jenkins credentials (`dockerhub`, `github`).
- Image: multi-stage, non-root user (`10001`), `HEALTHCHECK`, no debug mode, resource limits in the chart.
- Jenkins talks to the GitOps repo through `GIT_ASKPASS`: the token is never part of the clone URL, so it is not in `.git/config` or in the build log.
- Pods do not mount the service account token (`automountServiceAccountToken: false`) and have CPU, memory and ephemeral-storage requests and limits.
- Dependencies are pinned (`==`) and installed with `--only-binary=:all:`.
- SonarQube: `app = Flask(__name__)  # NOSONAR` marks the CSRF rule as a false positive (the app only reads data with GET, there are no forms).

## Exam sections -> where to find them

| Section | Where |
|---|---|
| 1 Git repository, Git Flow | all repos: `main`, `dev`, `feature/*`, tags |
| 3 Dockerize the app | `app/Dockerfile`, `app/docker-compose.yml` (branch `feature/aws-app`) |
| 4 Fix the bug | `app/app.py`, `app/tests/` (`feature/fix-bug`) |
| Terraform: EC2 builder | repo **project1-terraform**, folder `builder/` |
| 5 Jenkins (parallel lint + scan, build, push) | `Jenkinsfile` (`feature/jenkins-ci`) |
| 5.1 Azure DevOps (bonus) | `azure-pipelines.yml` (`feature/azure-pipeline`) |
| 7 Kubernetes | `k8s/` (`feature/k8s-manifests`) |
| Helm | `helm/flask-app/` (`feature/helm-chart`) |
| 8 Argo CD, ApplicationSets, dev/qa/prd | repo **project1-gitops** |
| Shared libraries (optional) | `shared-library/` (`feature/shared-library`) |

## Git Flow

- `main` only changes through a **pull request** from `dev` (no direct pushes by people). Every merge into `main` gets a tag (`v1.0.0`, ...).
- Every section is developed in its own `feature/*` branch, merged into `dev` (`--no-ff`), and `dev` goes to `main` with a pull request.
- The first versions of the Terraform and GitOps parts were written in this repo (branches `feature/terraform-builder`, `feature/gitops-environments`) and then moved to their own repositories in `feature/split-repos`.
- The Jenkins bot commits `Deploy ...` to `main` of **project1-gitops** (that is the GitOps hand-over to Argo CD).

## Blockers and notes

- The VPC `vpc-044604d0bfb707142` of the exam exists only in the instructor's account (see the `builder/` README in project1-terraform).
- Proof that everything runs: `docs/evidence/`.
