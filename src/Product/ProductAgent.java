package Product;

import Utilities.Constants;
import Utilities.DFInteraction;

import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.*;
import java.util.Date;
import java.util.Vector;
import java.util.ArrayList;
import java.util.StringTokenizer;
import jade.lang.acl.ACLMessage;
import jade.proto.AchieveREInitiator;
import jade.proto.ContractNetInitiator;
import jade.domain.FIPANames;
import jade.domain.FIPAException;
import jade.domain.FIPAAgentManagement.DFAgentDescription;

/**
* @author Ricardo Silva Peres <ricardo.peres@uninova.pt>
* @author Tiago Mega
*/
@SuppressWarnings("ALL")
public class ProductAgent extends Agent {
    
    String id;
    String lastInspectionResult = "OK";
    String chosenResourceLocation;
    String currentLocation = "Source";

    AID chosenResource;
    int currentStepIndex = 0;
    ArrayList<String> executionPlan = new ArrayList<>();
    
    @Override
    protected void setup() {
        Object[] args = this.getArguments();
        this.id = (String) args[0];
        this.executionPlan = this.getExecutionList((String) args[1]);
        System.out.println("Product launched: " + this.id + " Requires: " + executionPlan);

        // Start the main production execution sequence
        addBehaviour(new ProductionSequenceBehaviour());
    }

    @Override
    protected void takeDown() {
         super.takeDown(); //To change body of generated methods, choose Tools | Templates.
    }
    
    private ArrayList<String> getExecutionList(String productType){
        return switch (productType) {
            case "A" -> new ArrayList<>(Utilities.Constants.PROD_A);
            case "B" -> new ArrayList<>(Utilities.Constants.PROD_B);
            case "C" -> new ArrayList<>(Utilities.Constants.PROD_C);
            default -> null;
        };
    }

    /**
    * Main behavior that executes each skill in sequence
    */
    private class ProductionSequenceBehaviour extends SequentialBehaviour {
        public ProductionSequenceBehaviour() {
            super(ProductAgent.this);
        }

        @Override
        public void onStart() {
            super.onStart();

            // Add a sub-behavior for each skill in execution plan
            for (String skill : executionPlan) {
                if (skill.equals(Utilities.Constants.SK_QUALITY_CHECK)) {
                    // Add the entire QC + optional recovery as one atomic block
                    addSubBehaviour(new QualityCheckWithRecoveryBehaviour());
                } else {
                    addSubBehaviour(new ExecuteSingleSkillBehaviour(skill));
                }
            }

            // Terminate after all skills complete
            addSubBehaviour(new OneShotBehaviour() {
                @Override
                public void action() {
                    System.out.println("[" + id + "] All skills completed!");
                    doDelete();
                }
            });

        }

    }

    /**
    * Executes one skill: DF Search -> Negotiate -> Transport -> Execute
    */
    private class ExecuteSingleSkillBehaviour extends SequentialBehaviour {

        String skill;
        ArrayList<AID> capableResources = new ArrayList<>();

        public ExecuteSingleSkillBehaviour(String skill) {
            super(ProductAgent.this);
            this.skill = skill;
        }

        @Override
        public void onStart() {
            super.onStart();
            chosenResource = null;
            chosenResourceLocation = null;

            System.out.println("[" + id + "] ===== Executing skill: " + skill + " =====");

            // Step 1: Search DF for capable resources
            addSubBehaviour(new OneShotBehaviour() {
                @Override
                public void action() {
                    try {
                        DFAgentDescription[] results = DFInteraction.SearchInDFByName(skill, myAgent);
                        for (DFAgentDescription dfd : results) {
                            capableResources.add(dfd.getName());
                        }
                        System.out.println("[" + id + "] Found " + capableResources.size() + " resources for skill: " + skill);
                    } catch (FIPAException e) {
                        System.err.println("[" + id + "] Error searching DF: " + e);
                    }
                }
            });

            // Step 2: Negotiate with resources (ContractNet)
            addSubBehaviour(new NegotiateResourceBehaviour());

            // Step 3: Request transport
            addSubBehaviour(new RequestTransportBehaviour());

            // Step 4: Request skill execution
            addSubBehaviour(new RequestSkillExecutionBehaviour());
        }

        /**
        * Negotiate with resources using FIPA ContractNet protocol
        */
        private class NegotiateResourceBehaviour extends ContractNetInitiator {

            public NegotiateResourceBehaviour() {
                super(ProductAgent.this, new ACLMessage(ACLMessage.CFP));
            }

            @Override
            protected Vector prepareInitiations(ACLMessage dummy){
                ACLMessage cfp = new ACLMessage(ACLMessage.CFP);
                for (AID resource : capableResources) {
                    cfp.addReceiver(resource);
                }
                cfp.setProtocol(FIPANames.InteractionProtocol.FIPA_CONTRACT_NET);
                cfp.setOntology(Constants.ONTOLOGY_NEGOTIATE_RESOURCE);
                cfp.setContent(skill);
                cfp.setConversationId("negotiate-" + System.currentTimeMillis());
                cfp.setReplyWith("cfp-" + System.currentTimeMillis());
                cfp.setReplyByDate(new Date(System.currentTimeMillis() + 10000));
                return super.prepareInitiations(cfp);
            }

            @Override
            protected void handlePropose(ACLMessage propose, Vector acceptances) {
                System.out.println("[" + id + "] Proposal from " + propose.getSender().getLocalName() + ": " + propose.getContent());
            }

            @Override
            protected void handleRefuse(ACLMessage refuse) {
                System.out.println("[" + id + "] Refused by " + refuse.getSender().getLocalName());
            }

            @Override
            protected void handleAllResponses(Vector responses, Vector acceptances) {
                // Select best proposal based on metric
                double bestMetric = Double.MAX_VALUE;
                ACLMessage bestProposal = null;

                for (Object obj : responses) {
                    ACLMessage msg = (ACLMessage) obj;
                    if (msg.getPerformative() == ACLMessage.PROPOSE) {
                        try {
                            StringTokenizer st = new StringTokenizer(msg.getContent(), Constants.TOKEN);
                            double metric = Double.parseDouble(st.nextToken());

                            if (metric < bestMetric) {
                                bestMetric = metric;
                                bestProposal = msg;
                            }
                        } catch (Exception e) {
                            System.err.println("[" + id + "] Error parsing proposal: " + e);
                        }
                    }
                }

                // Nothing to accept or reject
                if (bestProposal == null) {
                    System.err.println("[" + id + "] No proposals received for: " + skill);
                    chosenResource = null;
                    chosenResourceLocation = null;
                    return;
                }

                // Accept best, reject others
                for (Object obj : responses) {
                    ACLMessage msg = (ACLMessage) obj;
                    ACLMessage reply = msg.createReply();

                    if (msg == bestProposal && msg.getPerformative() == ACLMessage.PROPOSE) {
                        reply.setPerformative(ACLMessage.ACCEPT_PROPOSAL);
                        chosenResource = msg.getSender();
                        System.out.println("[" + id + "] ACCEPTED: " +
                                chosenResource.getLocalName() + " (metric: " + bestMetric + ")");
                    } else if (msg.getPerformative() == ACLMessage.PROPOSE) {
                        reply.setPerformative(ACLMessage.REJECT_PROPOSAL);
                    }

                    //noinspection unchecked
                    acceptances.add(reply);
                }
            }

            @Override
            protected void handleInform(ACLMessage inform) {
                // Resource sends location in INFORM
                chosenResourceLocation = inform.getContent();
                System.out.println("[" + id + "] Resource confirmed at: " + chosenResourceLocation);
            }

            @Override
            protected void handleFailure(ACLMessage failure) {
                System.err.println("[" + id + "] Negotiation FAILED: " + failure.getContent());
            }
        }

        /**
        * Request transport from current to target location
        */
        @SuppressWarnings("rawtypes")
        private class RequestTransportBehaviour extends AchieveREInitiator {

            public RequestTransportBehaviour() {
                super(ProductAgent.this, new ACLMessage(ACLMessage.REQUEST));
            }

            @Override
            protected Vector prepareInitiations(ACLMessage dummy) {

                if (currentLocation.equals(chosenResourceLocation)) {
                    System.out.println("[" + id + "] Already at location: " + currentLocation);
                    return new Vector();
                }

                ACLMessage request = new ACLMessage(ACLMessage.REQUEST);
                try {
                    // Find transport agent
                    DFAgentDescription[] results = DFInteraction.SearchInDFByType( Constants.DFSERVICE_TRANSPORT, myAgent);

                    if (results.length > 0) {
                        request.addReceiver(results[0].getName());
                        request.setProtocol(FIPANames.InteractionProtocol.FIPA_REQUEST);
                        request.setOntology(Constants.ONTOLOGY_MOVE);
                        request.setContent(currentLocation + Constants.TOKEN + chosenResourceLocation);
                        request.setConversationId("transport-" + System.currentTimeMillis());
                        request.setReplyWith("req-" + System.currentTimeMillis());

                        System.out.println("[" + id + "] Requesting transport: " + currentLocation + " -> " + chosenResourceLocation);
                    } else {
                        System.err.println("[" + id + "] No transport agent found!");
                    }
                } catch (FIPAException e) {
                    System.err.println("[" + id + "] Error finding transport: " + e);
                }
                return super.prepareInitiations(request);
            }

            @Override
            protected void handleInform(ACLMessage inform) {
                currentLocation = chosenResourceLocation;
                System.out.println("[" + id + "] Transport complete. Now at: " + currentLocation);
            }

            @Override
            protected void handleRefuse(ACLMessage refuse) {
                System.err.println("[" + id + "] Transport REFUSED: " + refuse.getContent());
            }

            @Override
            protected void handleFailure(ACLMessage failure) {
                System.err.println("[" + id + "] Transport FAILED: " + failure.getContent());
            }
        }

        /**
        * Request skill execution from chosen resource
        */
        @SuppressWarnings("rawtypes")
        private class RequestSkillExecutionBehaviour extends AchieveREInitiator {

            public RequestSkillExecutionBehaviour() {
                super(ProductAgent.this, new ACLMessage(ACLMessage.REQUEST));
            }

            @Override
            protected Vector prepareInitiations(ACLMessage dummy) {
                if (chosenResource == null) {
                    System.err.println("[" + id + "] No resource chosen — skipping execution of: " + skill);
                    return new Vector();
                }

                ACLMessage request = new ACLMessage(ACLMessage.REQUEST);
                request.addReceiver(chosenResource);
                request.setProtocol(FIPANames.InteractionProtocol.FIPA_REQUEST);
                request.setOntology(Constants.ONTOLOGY_EXECUTE_SKILL);
                request.setContent(skill);
                request.setConversationId("execute-" + System.currentTimeMillis());
                request.setReplyWith("req-" + System.currentTimeMillis());

                System.out.println("[" + id + "] Requesting execution: " + skill +
                        " from " + chosenResource.getLocalName());
                return super.prepareInitiations(request);
            }

            @Override
            protected void handleInform(ACLMessage inform) {
                String content = inform.getContent();
                if (content != null && content.startsWith("INSPECTION:")) {
                    lastInspectionResult = content.substring("INSPECTION:".length());
                    System.out.println("[" + id + "] Inspection result: " + lastInspectionResult);
                } else lastInspectionResult = "OK";
                System.out.println("[" + id + "] Skill completed: " + skill);
                currentStepIndex++;
            }

            @Override
            protected void handleRefuse(ACLMessage refuse) {
                System.err.println("[" + id + "] Execution REFUSED: " + refuse.getContent());
            }

            @Override
            protected void handleFailure(ACLMessage failure) {
                System.err.println("[" + id + "] Execution FAILED: " + failure.getContent());
            }
        }

    }


    private class QualityCheckWithRecoveryBehaviour extends SequentialBehaviour {

        public QualityCheckWithRecoveryBehaviour() {
            super(ProductAgent.this);
        }

        @Override
        public void onStart() {
            super.onStart();

            // Step 1: Always do the quality check
            addSubBehaviour(new ExecuteSingleSkillBehaviour(Utilities.Constants.SK_QUALITY_CHECK));

            // Step 2: After QC, decide whether to recover
            addSubBehaviour(new OneShotBehaviour() {
                @Override
                public void action() {
                    if (lastInspectionResult.startsWith("NOK")) {
                        System.out.println("[" + id + "] NOK detected — initiating recovery.");
                        String glueSkill = chooseRecoveryGlueSkill(lastInspectionResult);

                        // Re-glue
                        addSubBehaviour(new ExecuteSingleSkillBehaviour(glueSkill));
                        // Re-inspect
                        addSubBehaviour(new ExecuteSingleSkillBehaviour(
                                Utilities.Constants.SK_QUALITY_CHECK));
                        // Log final result
                        addSubBehaviour(new OneShotBehaviour() {
                            @Override
                            public void action() {
                                System.out.println("[" + id + "] Recovery done. Final: "
                                        + lastInspectionResult);
                            }
                        });
                    }
                }
            });
        }
    }

    private String chooseRecoveryGlueSkill(String nokResult) {
        // nokResult format: "NOK:cx,cy,w,h"
        try {
            String[] parts = nokResult.substring(4).split(",");
            double cx = Double.parseDouble(parts[0]);
            double cy = Double.parseDouble(parts[1]);
            // Heuristic: defect on left (cx < 0.5*imgW) or top (cy < 0.5*imgH) → GlueStation1
            // Using normalised coords [0..1]; adjust if your API returns pixels
            if (cx < 0.5 || cy < 0.5) {
                return Utilities.Constants.SK_GLUE_TYPE_A; // served by GlueStation1
            } else {
                return Utilities.Constants.SK_GLUE_TYPE_C; // served by GlueStation2
             }
        } catch (Exception e) {
             return Utilities.Constants.SK_GLUE_TYPE_A; // default fallback
        }
    }
}
