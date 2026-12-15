#!/usr/bin/env bash
# Run from a reviewed, pushed checkout. Billable even while stopped.
set -euo pipefail
: "${AWS_REGION:?Choose an AWS region}"
: "${SSH_IPV4:?Set your own public IPv4 address}"
: "${KEY_PAIR:?Set a regional Lightsail SSH key pair name}"
: "${MAX_MONTHLY_USD:?Set a maximum instance list price in dollars}"
[[ $SSH_IPV4 =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]]
[[ $MAX_MONTHLY_USD =~ ^[0-9]+$ ]]
name=bacha-cafe-pickup
revision=$(git rev-parse HEAD)
git diff --quiet HEAD -- || { echo 'Commit and push changes first'; exit 1; }
lsaws(){ aws lightsail --region "$AWS_REGION" "$@"; }
aws sts get-caller-identity --region "$AWS_REGION"
lsaws get-key-pair --key-pair-name "$KEY_PAIR" --query keyPair.name
zone=$(lsaws get-regions --include-availability-zones --query "regions[?name=='$AWS_REGION'].availabilityZones[] | [?state=='available'].zoneName | [0]" --output text)
[[ $zone == "$AWS_REGION"? ]]
bundle=large_3_0
price=$(lsaws get-bundles --query "bundles[?bundleId=='$bundle' && isActive && ramSizeInGb==\`8\`].price | [0]" --output text)
awk -v p="$price" -v cap="$MAX_MONTHLY_USD" 'BEGIN {exit !(p+0>0 && p+0<=cap)}' || { echo "Bundle unavailable or over cap ($price)"; exit 1; }
echo "Linux Lightsail in $zone costs USD $price per month plus any extras. This is not a billing limit."
read -r -p "Type LAUNCH to create the instance: " answer
[[ $answer == LAUNCH ]]
script=$(mktemp)
trap 'rm -f "$script"' EXIT
sed "s/REVISION/$revision/" aws/bootstrap.sh >"$script"
lsaws create-instances --instance-names "$name" --availability-zone "$zone" \
  --blueprint-id ubuntu_24_04 --bundle-id "$bundle" --key-pair-name "$KEY_PAIR" \
  --ip-address-type dualstack --user-data "file://$script" --tags key=project,value=bacha-cafe
echo "Billing started. Remove with aws lightsail delete-instance --region $AWS_REGION --instance-name $name"
for i in {1..60}; do
  if [[ $(lsaws get-instance-state --instance-name "$name" --query state.name --output text) == running ]]; then
    lsaws put-instance-public-ports --instance-name "$name" --port-infos "fromPort=22,toPort=22,protocol=tcp,cidrs=[$SSH_IPV4/32]"
    lsaws get-instance --instance-name "$name" --query instance.publicIpAddress --output text
    exit 0
  fi
  sleep 5
done
echo "Startup timed out. Inspect firewall and delete the instance to stop billing." >&2
exit 1
