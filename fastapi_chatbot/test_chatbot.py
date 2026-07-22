
from db_chatbot_engine import ChatbotEngine, normalize

# Create engine
engine = ChatbotEngine()

print("="*80)
question = "donner moi les demandes de user feryel"
print("Testing question:", question)

result = engine.answer(question)

# Write to a file to avoid console Unicode issues
with open("test_chatbot_result.txt", "w", encoding="utf-8") as f:
    f.write(f"Result keys: {list(result.keys())}\n")
    f.write(f"Matched: {result.get('matched')}\n")
    f.write(f"Response text: {result.get('reponse')}\n")
    f.write(f"Response html: {result.get('reponse_html')}\n")

print("Success! Result written to test_chatbot_result.txt!")
print("="*80)
