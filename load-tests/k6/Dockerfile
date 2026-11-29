FROM grafana/k6:latest

COPY wotv-load-test.js /scripts/wotv-load-test.js
WORKDIR /scripts

ENTRYPOINT ["k6"]
CMD ["run", "wotv-load-test.js"]
