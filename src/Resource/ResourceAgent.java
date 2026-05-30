package Resource;

import Libraries.IResource;
import Utilities.Constants;
import Utilities.DFInteraction;

import jade.core.Agent;
import jade.core.behaviours.*;
import java.util.Arrays;
import java.util.logging.Level;
import java.util.logging.Logger;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;
import java.lang.reflect.InvocationTargetException;
import jade.proto.AchieveREResponder;
import jade.proto.ContractNetResponder;
import jade.domain.FIPANames;
import jade.domain.FIPAException;

/**
* @author Ricardo Silva Peres <ricardo.peres@uninova.pt>
* @author Tiago Mega
*/

public class ResourceAgent extends Agent {

    String id;
    String location;
    String description;
    String[] associatedSkills;

    IResource myLib;

    boolean busy = false;

    @Override
    protected void setup() {
        Object[] args = this.getArguments();
        this.id = (String) args[0];
        this.description = (String) args[1];

        // Load hardware library dynamically
        try {
            String className = "Libraries." + args[2];
            Class <?> cls = Class.forName(className);
            Object instance = cls.getDeclaredConstructor().newInstance();
            myLib = (IResource) instance;
        } catch (ClassNotFoundException | InstantiationException | IllegalAccessException ex) {
            Logger.getLogger(ResourceAgent.class.getName()).log(Level.SEVERE, null, ex);
        } catch (InvocationTargetException | NoSuchMethodException e) {
            throw new RuntimeException(e);
        }

        this.location = (String) args[3];

        myLib.init(this);
        this.associatedSkills = myLib.getSkills();
        System.out.println("Resource Deployed: " + this.id + " Executes: " + Arrays.toString(associatedSkills));

        // Register in DF with all skills as services
        registerInDF();

        // Add responder behaviours
        addContractNetResponder();
        addExecutionResponder();

    }

    /**
    * Register all skills in the DF
    */
    private void registerInDF() {
        try {
            DFInteraction.RegisterInDF(this, associatedSkills, Constants.DFSERVICE_RESOURCE);
            System.out.println("[" + id + "] Registered in DF with " + associatedSkills.length + " skills");
        } catch (FIPAException e) {
            System.err.println("[" + id + "] Error registering in DF: " + e);
        }
    }

    /**
    * Add ContractNet responder for negotiation
    */
    private void addContractNetResponder() {
        MessageTemplate template = MessageTemplate.and(MessageTemplate.MatchProtocol(FIPANames.InteractionProtocol.FIPA_CONTRACT_NET),
                                                       MessageTemplate.MatchOntology(Constants.ONTOLOGY_NEGOTIATE_RESOURCE)
        );

        addBehaviour(new ContractNetResponder(this, template) {

            @Override
            protected ACLMessage handleCfp(ACLMessage cfp) {
                String requestedSkill = cfp.getContent();
                ACLMessage reply = cfp.createReply();

                System.out.println("[" + id + "] CFP received for: " + requestedSkill + " from " + cfp.getSender().getLocalName());

                // Check if we have this skill
                boolean hasSkill = Arrays.asList(associatedSkills).contains(requestedSkill);

                if (hasSkill && !busy) {
                    // Generate proposal with metric (random for variation)
                    double metric = Math.random() * 100;
                    String proposalContent = metric + Constants.TOKEN + location;

                    reply.setPerformative(ACLMessage.PROPOSE);
                    reply.setContent(proposalContent);
                    System.out.println("[" + id + "] PROPOSE sent (metric: " + metric + ")");
                } else {
                    reply.setPerformative(ACLMessage.REFUSE);
                    reply.setContent(busy ? "Resource busy" : "Skill not available");
                    System.out.println("[" + id + "] REFUSE sent");
                }

                return reply;
            }

            @Override
            protected ACLMessage handleAcceptProposal(ACLMessage cfp, ACLMessage propose, ACLMessage accept) {
                System.out.println("[" + id + "] Proposal ACCEPTED by " + accept.getSender().getLocalName());

                busy = true;

                ACLMessage inform = accept.createReply();
                inform.setPerformative(ACLMessage.INFORM);
                inform.setContent(location);

                return inform;
            }

            @Override
            protected void handleRejectProposal(ACLMessage cfp, ACLMessage propose, ACLMessage reject) {
                System.out.println("[" + id + "] Proposal REJECTED by " + reject.getSender().getLocalName());
            }

        });

    }

    /**
    * Add execution request responder
    */
    private void addExecutionResponder() {
        MessageTemplate template = MessageTemplate.and(MessageTemplate.MatchProtocol(FIPANames.InteractionProtocol.FIPA_REQUEST),
                                                       MessageTemplate.MatchOntology(Constants.ONTOLOGY_EXECUTE_SKILL)
        );

        addBehaviour(new AchieveREResponder(this, template) {

            @Override
            protected ACLMessage handleRequest(ACLMessage request) {
                String requestedSkill = request.getContent();
                ACLMessage response = request.createReply();

                System.out.println("[" + id + "] Execution REQUEST for: " + requestedSkill + " from " + request.getSender().getLocalName());

                boolean hasSkill = Arrays.asList(associatedSkills).contains(requestedSkill);

                if (hasSkill) {
                    response.setPerformative(ACLMessage.AGREE);
                    System.out.println("[" + id + "] AGREE sent");
                } else {
                    response.setPerformative(ACLMessage.REFUSE);
                    response.setContent("Skill not available");
                    System.out.println("[" + id + "] REFUSE sent");
                }

                return response;
            }

            @Override
            protected ACLMessage prepareResultNotification(ACLMessage request, ACLMessage response) {
                String requestedSkill = request.getContent();

                System.out.println("[" + id + "] Executing skill: " + requestedSkill + "...");

                // Execute using hardware library
                boolean success = myLib.executeSkill(requestedSkill);

                ACLMessage result = request.createReply();

                if (success) {
                    result.setPerformative(ACLMessage.INFORM);
                    if (requestedSkill.equals(Constants.SK_QUALITY_CHECK)) {
                        String inspResult = myLib.getLastInspectionResult();
                        result.setContent("INSPECTION:" + inspResult); // e.g. "INSPECTION:NOK:120.0,80.0,30.0,25.0"
                    } else {
                        result.setContent("Skill executed successfully");
                    }
                    System.out.println("[" + id + "] Execution completed: " + requestedSkill);
                } else {
                    result.setPerformative(ACLMessage.FAILURE);
                    result.setContent("Execution failed");
                    System.err.println("[" + id + "] Execution FAILED: " + requestedSkill);
                }

                busy = false;
                return result;
            }

        });

    }

    @Override
    protected void takeDown() {
        super.takeDown();
    }
}
