package Order;

import Product.ProductAgent;

import jade.core.Agent;
import jade.core.behaviours.*;
import java.util.Map;
import java.util.List;
import java.util.HashMap;
import java.util.ArrayList;
import jade.wrapper.AgentController;
import jade.wrapper.StaleProxyException;

/**
* @author Tiago Mega
*/

public class OrderAgent extends Agent {

    int productA;
    int productB;
    int productC;

    private int productCounter = 0;

    @Override
    protected void setup() {
        Object[] args = this.getArguments();
        this.productA= Integer.parseInt(args[0].toString());
        this.productB= Integer.parseInt(args[1].toString());
        this.productC= Integer.parseInt(args[2].toString());

        System.out.println("Order Received " + " ProductsA " + productA + " ProductsB " + productB + " ProductsC " + productC);

        // Create production mix and launch products
        addBehaviour(new CreateProductionMixBehaviour());

    }

    @Override
    protected void takeDown() {
        System.out.println("[OrderAgent] All products launched. Terminating.");
    }

    /**
    * Launches a single product agent
    */
    private void launchProduct(String productType) throws StaleProxyException {
        ProductAgent newProduct = new ProductAgent();
        String id = "Product" + this.productCounter;
        newProduct.setArguments(new Object[] {id, productType} );
        AgentController agent = this.getContainerController().acceptNewAgent(id, newProduct);
        agent.start();
        this.productCounter++;
        System.out.println("[OrderAgent] Launched: " + id + " (Type: " + productType + ")");
    }

    /**
    * Creates balanced production mix and launches product agents
    */
    private class CreateProductionMixBehaviour extends OneShotBehaviour {

        @Override
        public void action() {
            // Generate balanced sequence
            List<String> productionSequence = generateBalancedSequence(productA, productB, productC);

            System.out.println("[OrderAgent] Production sequence generated:");
            System.out.println("[OrderAgent] " + productionSequence);
            System.out.println("[OrderAgent] Launching products...\n");

            // Launch products according to sequence
            for (String productType : productionSequence) {
                try {
                    launchProduct(productType);
                    Thread.sleep(500); // Small delay between launches
                } catch (StaleProxyException | InterruptedException e) {
                    System.err.println("[OrderAgent] Error launching product: " + e);
                }
            }

            System.out.println("\n[OrderAgent] All " + productionSequence.size() + " products launched successfully!");

            // Terminate order agent
            doDelete();
        }

        /**
        * Generates a balanced sequence avoiding more than 2 consecutive of same type
        */
        private List<String> generateBalancedSequence(int a, int b, int c) {
            List<String> sequence = new ArrayList<>();

            Map<String, Integer> remaining = new HashMap<>();
            remaining.put("A", a);
            remaining.put("B", b);
            remaining.put("C", c);

            String lastType = "";

            int total = a + b + c;
            int consecutiveCount = 0;

            while (sequence.size() < total) {
                String nextType = selectNextProduct(remaining, lastType, consecutiveCount);

                if (nextType != null) {
                    sequence.add(nextType);
                    remaining.put(nextType, remaining.get(nextType) - 1);

                    if (nextType.equals(lastType)) {
                        consecutiveCount++;
                    } else {
                        consecutiveCount = 1;
                        lastType = nextType;
                    }
                }
            }

            return sequence;
        }

        /**
        * Selects next product maintaining balance and avoiding >2 consecutive
        */
        private String selectNextProduct(Map<String, Integer> remaining, String lastType, int consecutiveCount) {
            int totalRemaining = remaining.values().stream().mapToInt(Integer::intValue).sum();

            if (totalRemaining == 0) return null;

            // Build candidates list (excluding last type if consecutiveCount >= 2)
            List<String> candidates = new ArrayList<>();

            for (String type : remaining.keySet()) {
                if (remaining.get(type) > 0) {
                    if (type.equals(lastType) && consecutiveCount >= 2) {
                        continue; // Avoid more than 2 consecutive
                    }
                    candidates.add(type);
                }
            }

            // If no candidates, allow consecutive (all others exhausted)
            if (candidates.isEmpty()) {
                for (String type : remaining.keySet()) {
                    if (remaining.get(type) > 0) {
                        candidates.add(type);
                    }
                }
            }

            if (candidates.isEmpty()) return null;

            // Weighted random selection based on remaining quantities
            Map<String, Double> weights = new HashMap<>();
            double totalWeight = 0;

            for (String candidate : candidates) {
                double weight = (double) remaining.get(candidate) / totalRemaining;
                weights.put(candidate, weight);
                totalWeight += weight;
            }

            double randomValue = Math.random() * totalWeight;
            double cumulative = 0;

            for (String candidate : candidates) {
                cumulative += weights.get(candidate);
                if (randomValue <= cumulative) {
                    return candidate;
                }
            }

            return candidates.getFirst();
        }

    }

}