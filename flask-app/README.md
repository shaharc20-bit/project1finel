# flask-app/ - Helm chart that deploys the Flask AWS Monitor

```
flask-app/
  Chart.yaml
  values.yaml                 defaults: image, replicas, service, ingress, aws keys, resources
  values-dev.yaml             per environment: replicas, service type / nodePort, ingress, resources
  values-qa.yaml
  values-prd.yaml
  aws-values.yaml.example     template for the AWS keys (copy to aws-values.yaml - git-ignored)
  templates/ deployment.yaml  service.yaml  ingress.yaml  secret.yaml  configmap.yaml
```

## What was implemented
- Deployment: image from Docker Hub (`shaharc20/flask-aws-monitor`), `replicaCount`, resource requests and limits.
- **ConfigMap** (`<release>-config`): `PORT` and `AWS_REGION`. The Deployment loads it with `envFrom` (`configMapRef`), together with the optional AWS Secret. `PORT` is the same value as `service.port`, which is also the `containerPort` and the Service `targetPort`: **changing `service.port` in the values changes the port of the app itself** (the app reads `PORT`).
- Per-environment values: `values-dev.yaml`, `values-qa.yaml`, `values-prd.yaml` (replicas, NodePort 30501 / 30502, prd = ClusterIP + Ingress, limits).
- Service: `ClusterIP`, `NodePort` (with `service.nodePort`) or `LoadBalancer`, port 5001 - chosen per environment in `values.yaml`.
- Ingress (bonus): `ingress.enabled=true`, host and path.
- AWS keys as environment variables from a Secret. The keys live in **`aws-values.yaml`** which is in `.gitignore`. Without keys the pods use the IAM role of the EC2 node.
- Jenkins renders the chart with `helm template -f values-dev.yaml --set image.tag=<tag>` into `systems/devops/dev/flask-aws-monitor.yaml` of the GitOps repo (project1-gitops); Argo CD deploys that manifest. qa and prd are rendered the same way with their values file when a version is promoted (see the GitOps README).

## Missing / blockers
- None. The chart is the folder `flask-app/` at the top of the repo (the old `helm/` folder was removed on purpose).

## Use (needs a Kubernetes cluster, e.g. the k3s on the server)
```bash
cp flask-app/aws-values.yaml.example aws-values.yaml     # fill in the keys (optional on EC2 with an IAM role)
helm lint flask-app
helm install flask-monitor ./flask-app -f aws-values.yaml
kubectl get pods,svc
kubectl get svc flask-monitor                                  # EXTERNAL-IP, then http://<ip>:5001/

helm upgrade flask-monitor ./flask-app --set replicaCount=3
helm history flask-monitor
helm rollback flask-monitor 1
```
Ingress (bonus): `--set ingress.enabled=true --set ingress.host=flask.example.com`.
Without a cluster: `helm template flask-monitor ./flask-app` prints the manifests.

Render an environment (the same command Jenkins runs for dev):
```bash
helm template flask-app flask-app -f flask-app/values-qa.yaml --set image.tag=<tag> > flask-aws-monitor.yaml
```
