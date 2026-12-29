# Drift simulation

`Sim.java` runs the project's own `AdaptiveThreshold` class on 1,500 synthetic questions whose "safe" similarity level shifts at query 700, and compares it with static thresholds of 0.92 and 0.80. `sim.csv` is the output used for the graphs in the paper.

Run it after `mvn clean package`:

```
java -cp target/classes simulation/Sim.java > simulation/mysim.csv
```

The seed is fixed, so the output is identical to `sim.csv`. This is a synthetic experiment that illustrates the estimator; it is not a benchmark on real traffic.
