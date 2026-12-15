# Private AWS demo

No infrastructure is created by a push. The optional script launches a single billable Lightsail host. Use a dedicated sandbox with billing alerts. It checks the base monthly price before launch. Transfer, taxes and other resources may cost extra. Free credits are temporary. Stopping the instance does not end charges.

Use AWS CLI v2 with a short-lived authenticated profile, a regional Lightsail SSH key pair and an unused instance name bacha-cafe-pickup. Run from the root of a clean checkout pushed to this public repository. Set SSH_IPV4 to your public IPv4 address and KEY_PAIR to your Lightsail key name.

```bash
export AWS_REGION=us-east-1 MAX_MONTHLY_USD=44
export SSH_IPV4=YOUR_PUBLIC_IPV4 KEY_PAIR=YOUR_KEY_NAME
bash aws/launch.sh
```

Verify the account, region and list price before accepting. The bootstrap checks out your exact commit and generates secrets on the host. The script restricts inbound traffic to your SSH address after launch. Check the firewall in Lightsail if interrupted. Verify the host fingerprint before connecting. Replace HOST and the key path below.

```bash
ssh -i ~/.ssh/cafe.pem -L 8080:127.0.0.1:8080 ubuntu@HOST
sudo cloud-init status --wait
sudo test -f /opt/cafe-ready
cd /opt/bacha-cafe
sudo docker compose ps
curl -fsS http://localhost:8080/api/v1/products
```

Open http://localhost:8080 on your computer while connected. If bootstrap fails, inspect /var/log/cloud-init-output.log. This deployment has no public web endpoint, managed backups or high availability. Before public use add TLS and ingress controls, isolate database roles, rotate secrets, upgrade and scan dependencies, and test backups and recovery.

**Remove the demo after use.** Deletion destroys the host and its local orders, PostgreSQL, Kafka and metrics volumes. Confirm the account, region and project tag first.

```bash
aws lightsail get-instance --region "$AWS_REGION" --instance-name bacha-cafe-pickup --query instance.tags
aws lightsail delete-instance --region "$AWS_REGION" --instance-name bacha-cafe-pickup
```
