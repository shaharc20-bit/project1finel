def call(Map args) {
    String repo = args.repo
    String branch = args.get('branch', 'main')
    String source = args.source
    String targetFile = args.file
    String tag = args.tag
    String credentialsId = args.get('credentialsId', 'github')

    withCredentials([usernamePassword(credentialsId: credentialsId, usernameVariable: 'GIT_USER', passwordVariable: 'GIT_TOKEN')]) {
        sh """
            rm -rf gitops-work
            git clone --branch ${branch} https://\${GIT_USER}:\${GIT_TOKEN}@${repo} gitops-work
            mkdir -p gitops-work/\$(dirname ${targetFile})
            cp ${source} gitops-work/${targetFile}
            cd gitops-work
            git config user.name jenkins
            git config user.email jenkins@builder.local
            git add ${targetFile}
            if git diff --cached --quiet; then
                echo 'GitOps repo already has this manifest'
                exit 0
            fi
            git commit -m 'Deploy ${tag} (${targetFile})'
            pushed=false
            for attempt in 1 2 3; do
                if git push origin ${branch}; then
                    pushed=true
                    break
                fi
                echo "push rejected (attempt \$attempt), rebasing"
                git pull --rebase origin ${branch}
            done
            if [ "\$pushed" != "true" ]; then
                echo 'ERROR: push to the GitOps repo failed after 3 attempts'
                exit 1
            fi
        """
    }
}
